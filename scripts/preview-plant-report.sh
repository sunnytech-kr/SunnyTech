#!/usr/bin/env bash
# Exercise the FastAPI route with synthetic annual figures and a local Ollama model.
set -euo pipefail
cd "$(dirname "$0")/.."
export AI_CHAT_COMPLETIONS_URL=http://127.0.0.1:11434/v1/chat/completions
export AI_CHAT_MODEL="${1:-gemma3:4b}"
unset AI_CHAT_API_KEY GMS_KEY
"${PYTHON:-python3}" -B - <<'PY'
import os
import secrets
from fastapi.testclient import TestClient
from ai.main import app
from ai.test_service import analysis_body

token = os.environ["AI_SERVICE_TOKEN"] = secrets.token_hex(24)
with TestClient(app) as client:
    result = client.post(
        "/internal/v1/plant-analysis",
        headers={"Authorization": f"Bearer {token}"},
        json=analysis_body(),
    )
    result.raise_for_status()
    report = result.json()
    print("예시 데이터 ·", report["status"])
    print(report["summary"])
    if report["status"] != "COMPLETED":
        raise SystemExit("기본 설명입니다. Ollama 실행 상태, 모델 로딩 및 응답 형식을 확인하세요.")
PY
