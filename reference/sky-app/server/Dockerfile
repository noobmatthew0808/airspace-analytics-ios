# Go cross-compiles on the build machine for the target platform, so a multi-arch build
# (amd64 + arm64) needs no emulation.
FROM --platform=$BUILDPLATFORM golang:1.26-alpine AS build
ARG TARGETOS TARGETARCH
ARG VERSION=dev
WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download
COPY . .
RUN CGO_ENABLED=0 GOOS=$TARGETOS GOARCH=$TARGETARCH go build -trimpath -ldflags="-s -w -X main.version=${VERSION}" -o /out/sky-alert ./cmd/sky-alert

FROM gcr.io/distroless/static-debian12:nonroot
LABEL org.opencontainers.image.source="https://github.com/ap-andersson/sky-app" \
      org.opencontainers.image.description="sky-alert: alert server for Sky App" \
      org.opencontainers.image.licenses="GPL-3.0-or-later"
COPY --from=build /out/sky-alert /sky-alert
EXPOSE 8000
ENTRYPOINT ["/sky-alert"]
