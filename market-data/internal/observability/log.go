package observability

import (
	"context"
	"log/slog"
)

type loggerKey struct{}

// WithLogger passes job fields to collectors and provider attempts, including
// parallel price workers. CLI commands without a job use the process logger.
func WithLogger(ctx context.Context, logger *slog.Logger) context.Context {
	return context.WithValue(ctx, loggerKey{}, logger)
}

func Logger(ctx context.Context) *slog.Logger {
	if logger, ok := ctx.Value(loggerKey{}).(*slog.Logger); ok {
		return logger
	}
	return slog.Default()
}
