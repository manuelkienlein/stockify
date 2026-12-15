package config

import (
	"errors"
	"log/slog"
	"strings"

	"github.com/spf13/viper"
)

// Environment holds process-only settings. Keep credentials out of the YAML
// schema and never include this struct in logs or configuration summaries.
type Environment struct {
	DatabaseURL string
	APIKey      string
	AdminKey    string
	EODHDToken  string
	SECContact  string
	LogLevel    slog.Level
}

func LoadEnvironment() (Environment, error) {
	v := viper.New()
	v.AutomaticEnv()
	v.SetDefault("LOG_LEVEL", "info")
	var level slog.Level
	if err := level.UnmarshalText([]byte(v.GetString("LOG_LEVEL"))); err != nil {
		return Environment{}, errors.New("invalid LOG_LEVEL")
	}
	return Environment{
		DatabaseURL: v.GetString("DATABASE_URL"),
		APIKey:      strings.TrimSpace(v.GetString("MARKET_DATA_API_KEY")),
		AdminKey:    strings.TrimSpace(v.GetString("MARKET_DATA_ADMIN_KEY")),
		EODHDToken:  strings.TrimSpace(v.GetString("EODHD_API_TOKEN")),
		SECContact:  strings.TrimSpace(v.GetString("SEC_CONTACT")),
		LogLevel:    level,
	}, nil
}
