#!/usr/bin/env bash
# 状态服务守护：8778 用新判定（日志是否在写），挂了自动拉起。
cd "$(dirname "$0")" || exit 1
while true; do
  WHALE_STATE_PORT=8778 node state-server.mjs >> /tmp/whale-state.log 2>&1
  sleep 2
done
