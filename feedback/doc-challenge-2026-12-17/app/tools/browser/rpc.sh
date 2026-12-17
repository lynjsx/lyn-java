#!/bin/sh
# usage: rpc.sh '<json body>'
curl -s -w ' [%{http_code} %{time_total}s]\n' -H 'X-Lyn-Rpc: 1' -H 'Content-Type: application/json' --data-binary "$1" http://127.0.0.1:${PORT:-9210}/_lyn/rpc
