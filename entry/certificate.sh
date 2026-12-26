#!/bin/sh
# 首次启动时生成自签名证书，保存在数据卷里。更新入口后证书不变，浏览器不用重新确认。
set -eu
[ -s /certs/tls.crt ] && [ -s /certs/tls.key ] && exit 0
umask 077
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -days 3650 \
  -subj "/CN=GoldCage" -addext "subjectAltName=DNS:localhost,IP:127.0.0.1" \
  -keyout /certs/tls.key.new -out /certs/tls.crt.new 2>/dev/null
mv /certs/tls.key.new /certs/tls.key
mv /certs/tls.crt.new /certs/tls.crt
