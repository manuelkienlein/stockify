FROM golang:1.26-alpine AS build
WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download
COPY cmd/ cmd/
COPY internal/ internal/
RUN CGO_ENABLED=0 go build -mod=readonly -trimpath -ldflags="-s -w" -o /market-data ./cmd/market-data

FROM alpine:3.23
RUN apk add --no-cache ca-certificates && addgroup -S market && adduser -S -G market -u 10001 market \
    && mkdir -p /data/archive && chown market:market /data/archive
WORKDIR /app
COPY --from=build /market-data /usr/local/bin/market-data
COPY config.yaml ./
COPY init/instruments.csv init/currencies.csv ./init/
USER market
EXPOSE 8080
ENTRYPOINT ["market-data"]
CMD ["serve"]
