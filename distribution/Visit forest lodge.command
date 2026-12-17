#!/bin/zsh
set -euo pipefail
exec "${0:A:h}/Play with local models.command" --crew --lodge "$@"
