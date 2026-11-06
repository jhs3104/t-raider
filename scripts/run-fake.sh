#!/usr/bin/env bash
# 키와 DB 없이 fake 프로필(H2, 가짜 어댑터)로 앱을 띄운다.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
exec ./gradlew :app:bootRun --args='--spring.profiles.active=fake'
