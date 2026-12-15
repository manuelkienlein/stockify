FROM golang:1.26.12-alpine AS build
WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download
COPY cmd/ cmd/
COPY internal/ internal/
ARG VERSION=dev
ARG REVISION=unknown
RUN CGO_ENABLED=0 go build -mod=readonly -trimpath -ldflags="-s -w -X stockify/market-data/internal/buildinfo.Version=${VERSION} -X stockify/market-data/internal/buildinfo.Revision=${REVISION}" -o /market-data ./cmd/market-data

FROM alpine:3.23
# Pick up security fixes published since the base image was built.
RUN apk upgrade --no-cache \
    && apk add --no-cache ca-certificates \
    && addgroup -S market \
    && adduser -S -G market -u 10001 market \
    && mkdir -p /data/archive \
    && chown market:market /data/archive
WORKDIR /app
COPY --from=build /market-data /usr/local/bin/market-data
COPY config.yaml ./
COPY init/instruments.csv init/currencies.csv ./init/
USER market
EXPOSE 8080
ENTRYPOINT ["market-data"]
CMD ["serve"]
