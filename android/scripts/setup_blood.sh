#!/usr/bin/env bash
set -euo pipefail

curl -fsSL https://blood-lang.org/install.sh | sh
export PATH="$HOME/.blood/bin:$PATH"
blood --version
