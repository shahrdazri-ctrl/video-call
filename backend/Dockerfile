# syntax=docker/dockerfile:1
# Aether gateway: static Go binary on a distroless base.
FROM golang:1.24-alpine AS build
ENV GOTOOLCHAIN=local CGO_ENABLED=0
WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download
COPY . .
RUN go build -trimpath -ldflags="-s -w" -o /out/gateway ./cmd/gateway

FROM gcr.io/distroless/static-debian12:nonroot
COPY --from=build /out/gateway /gateway
USER nonroot:nonroot
EXPOSE 8443/tcp 8443/udp
ENTRYPOINT ["/gateway"]
