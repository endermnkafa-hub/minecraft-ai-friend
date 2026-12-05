from __future__ import annotations

import time
from dataclasses import dataclass
from typing import Any
import httpx

from app.config import OllamaConfig


@dataclass
class ChatResult:
    content: str
    model: str
    tokens_per_sec: float
    prompt_tokens: int
    eval_tokens: int
    total_ms: float
    ttft_ms: float | None = None


class OllamaClient:
    def __init__(self, config: OllamaConfig) -> None:
        self.config = config
        self.base_url = config.base_url.rstrip("/")

    async def check_health(self) -> dict[str, Any]:
        try:
            async with httpx.AsyncClient(timeout=5.0) as client:
                r = await client.get(f"{self.base_url}/api/tags")
                r.raise_for_status()
                models = [m.get("name", "") for m in r.json().get("models", [])]
                has_model = any(
                    m == self.config.model or m.startswith(f"{self.config.model}:")
                    for m in models
                )
                return {
                    "ollama_reachable": True,
                    "configured_model": self.config.model,
                    "model_installed": has_model,
                    "installed_models": models,
                }
        except Exception as exc:
            return {
                "ollama_reachable": False,
                "configured_model": self.config.model,
                "model_installed": False,
                "error": str(exc),
            }

    async def chat(
        self,
        messages: list[dict[str, str]],
        think: bool | None = None,
        temperature: float | None = None,
        json_mode: bool = False,
    ) -> ChatResult:
        use_think = self.config.think_in_chat if think is None else think
        payload: dict[str, Any] = {
            "model": self.config.model,
            "messages": messages,
            "stream": False,
            "think": use_think,
            "keep_alive": self.config.keep_alive,
            "options": {
                "num_ctx": self.config.num_ctx,
                "temperature": self.config.temperature if temperature is None else temperature,
                "top_p": self.config.top_p,
                "repeat_penalty": self.config.repeat_penalty,
            },
        }
        if json_mode:
            payload["format"] = "json"

        t0 = time.perf_counter()
        async with httpx.AsyncClient(timeout=self.config.timeout_seconds) as client:
            resp = await client.post(f"{self.base_url}/api/chat", json=payload)
            resp.raise_for_status()
            data = resp.json()
        total_ms = (time.perf_counter() - t0) * 1000.0

        content = (data.get("message") or {}).get("content", "").strip()
        eval_count = int(data.get("eval_count") or 0)
        prompt_count = int(data.get("prompt_eval_count") or 0)
        eval_ns = int(data.get("eval_duration") or 0)
        prompt_ns = int(data.get("prompt_eval_duration") or 0)

        tok_s = (eval_count / (eval_ns / 1e9)) if eval_ns > 0 else 0.0
        ttft_ms = (prompt_ns / 1e6) if prompt_ns > 0 else None

        return ChatResult(
            content=content,
            model=data.get("model", self.config.model),
            tokens_per_sec=round(tok_s, 2),
            prompt_tokens=prompt_count,
            eval_tokens=eval_count,
            total_ms=round(total_ms, 1),
            ttft_ms=round(ttft_ms, 1) if ttft_ms is not None else None,
        )
