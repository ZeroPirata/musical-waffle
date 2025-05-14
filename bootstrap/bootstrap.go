package bootstrap

import (
	"zeropirata-chat/config/logger"

	"github.com/joho/godotenv"
)

func LoadEnv() {
	if err := godotenv.Load(); err != nil {
		logger.AppLogger.Warn("Erro ao carregar .env: %v", err)
	}
}
