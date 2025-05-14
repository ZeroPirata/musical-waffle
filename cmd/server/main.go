// main.go
package main

import (
	"flag"
	"fmt"
	"log"
	"net"
	"zeropirata-chat/bootstrap"
	"zeropirata-chat/server"
	server_pb "zeropirata-chat/server/pb"

	"google.golang.org/grpc"
)

const (
	port = ":50051"
)

func main() {
	debug := flag.Bool("debug", false, "Habilita logs no console (stdout/stderr) em vez de arquivo.")
	flag.Parse()

	bootstrap.InitLogger(*debug, "zeropirata-grpc")
	bootstrap.LoadEnv()

	log.Println("Iniciando servidor gRPC...")

	lis, err := net.Listen("tcp", port)
	if err != nil {
		log.Fatalf("falha ao ouvir na porta %s: %v", port, err)
	}
	fmt.Printf("Servidor gRPC ouvindo em %s\n", port)

	s := grpc.NewServer()
	chatServer := server.NewServer()

	server_pb.RegisterChatServiceServer(s, chatServer)
	log.Println("Serviço de chat registrado com sucesso.")

	if err := s.Serve(lis); err != nil {
		log.Fatalf("falha ao servir o servidor gRPC: %v", err)
	}
}
