package server

import (
	"context"
	"fmt"
	"io"
	"sync"

	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"

	"zeropirata-chat/config/logger"
	server_pb "zeropirata-chat/server/pb"
)

type GrpcServer struct {
	server_pb.UnimplementedChatServiceServer
	canais map[string]map[string]*chatStream
	mu     sync.RWMutex
}

type chatStream struct {
	stream   server_pb.ChatService_ChatServer
	sendChan chan *server_pb.ChatMessage
	ctx      context.Context
	cancel   context.CancelFunc
}

func NewServer() *GrpcServer {
	return &GrpcServer{
		canais: make(map[string]map[string]*chatStream),
	}
}

func (s *GrpcServer) Chat(stream server_pb.ChatService_ChatServer) error {
	ctx, cancel := context.WithCancel(stream.Context())
	defer cancel()

	sendCh := make(chan *server_pb.ChatMessage, 100)
	go func() {
		defer logger.AppLogger.Info("Goroutine de envio finalizada para um cliente.")
		for {
			select {
			case msg, ok := <-sendCh:
				if !ok {
					logger.AppLogger.Warn("canal de comunicação fechado")
					return
				}
				if err := stream.Send(msg); err != nil {
					msgError := fmt.Sprintf("Falha ao enviar msg: %w", err)
					logger.AppLogger.Error(msgError)
					cancel()
					return
				}
			case <-ctx.Done():
				logger.AppLogger.Warn("Contexto da aplicação encerrado")
				return
			}
		}
	}()

	primeiraMsg, err := stream.Recv()
	if err != nil {
		if err == io.EOF {
			logger.AppLogger.Warn("Cliente desconectou antes do envio da primeira mensagem")
		} else {
			logger.AppLogger.Error("Erro ao receber primeira mensagem, ", fmt.Sprintf("%s", err))
		}
		return err
	}

	canal := primeiraMsg.Canais
	usuario := primeiraMsg.Nickname

	if canal == "" || usuario == "" {
		return status.Errorf(codes.InvalidArgument, "Usuario ou Canal não podem ser vazios")
	}

	msg := fmt.Sprintf("Cliente [%s] se conectou dentro do canal #%s", usuario, canal)
	logger.AppLogger.Info(msg)

	s.mu.Lock()
	if s.canais[canal] == nil {
		s.canais[canal] = make(map[string]*chatStream)
		logger.AppLogger.Info(fmt.Sprintf("Chat criado: %s", canal))
	}

	if _, conectado := s.canais[canal][usuario]; conectado {
		s.mu.Unlock()
		logger.AppLogger.Info(fmt.Sprintf("Usuario :%s já conectado dentro de %s", usuario, canal))
		return status.Error(codes.AlreadyExists, "Já existe conexão deste usuario neste canal")
	}

	cliente := &chatStream{
		stream:   stream,
		sendChan: sendCh,
		ctx:      ctx,
		cancel:   cancel,
	}

	s.canais[canal][usuario] = cliente
	s.mu.Unlock()

	go func() {
		defer func() {
			s.removerClient(canal, usuario, cliente.sendChan)
			cancel()
		}()
		for {
			select {
			case <-ctx.Done():
				return
			default:
			}
			in, err := stream.Recv()
			if err == io.EOF {
				return
			}
			if err != nil {
				return
			}
			s.broadcastMessage(in)
		}
	}()
	<-ctx.Done()
	return ctx.Err()
}

func (s *GrpcServer) broadcastMessage(msg *server_pb.ChatMessage) {
	s.mu.RLock()
	channelStreams, ok := s.canais[msg.Canais]
	s.mu.RUnlock()
	if !ok {
		return
	}
	for _, client := range channelStreams {
		select {
		case <-client.ctx.Done():
			continue
		default:
			//
		}
		select {
		case client.sendChan <- msg:
		default:
		}
	}
}

func (s *GrpcServer) removerClient(canal string, usuario string, sendchan chan *server_pb.ChatMessage) {
	s.mu.Lock()
	defer s.mu.Unlock()

	if canalTransmissao, ok := s.canais[canal]; ok {
		if _, ok := canalTransmissao[usuario]; ok {
			delete(canalTransmissao, usuario)
			logger.AppLogger.Info(fmt.Sprintf("Cliente %s removido do canal: %s", usuario, canal))
			if len(canalTransmissao) == 0 {
				delete(s.canais, canal)
				logger.AppLogger.Info(fmt.Sprintf("Canal removido %s", canal))
			}
		}
	}
	close(sendchan)

}
