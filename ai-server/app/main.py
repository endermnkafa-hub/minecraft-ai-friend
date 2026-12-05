from __future__ import annotations

import asyncio
import json
from pathlib import Path
from typing import Any

from fastapi import FastAPI, WebSocket, WebSocketDisconnect
from pydantic import BaseModel

from app.config import get_base_dir, load_config, load_core_personality
from app.llm.ollama_client import OllamaClient
from app.memory.store import MemoryStore, VALID_CATEGORIES
from app.personality.prompt_builder import (
    VALID_ACTIONS,
    build_memory_extraction_prompt,
    build_system_prompt,
)
from app.research.wiki_client import WikiResearchClient

cfg = load_config()
core_personality = load_core_personality(cfg.personality.core_path)
db_path = Path(cfg.memory.db_path)
if not db_path.is_absolute():
    db_path = get_base_dir() / db_path

memory_store = MemoryStore(db_path)
wiki_client = WikiResearchClient(db_path)
ollama = OllamaClient(cfg.ollama)

app = FastAPI(title="Minecraft AI Friend Server", version="0.4.0")


class ChatRequest(BaseModel):
    sender: str = "Oyuncu"
    message: str
    game_context: dict[str, Any] | None = None
    think: bool | None = None


class MemoryCreateRequest(BaseModel):
    category: str
    content: str
    importance: int = 3
    tags: str = ""


def parse_reply_and_action(raw_text: str) -> tuple[str, str]:
    text = raw_text.strip()
    start = text.find("{")
    end = text.rfind("}")
    if start != -1 and end != -1 and end > start:
        try:
            obj = json.loads(text[start : end + 1])
            reply = str(obj.get("reply") or "").strip()
            action = str(obj.get("action") or "none").strip().lower()
            if action not in VALID_ACTIONS:
                action = "none"
            if reply:
                return reply, action
        except Exception:
            pass
    return text, "none"


async def _extract_memories_background(player_msg: str, ai_reply: str) -> None:
    if not cfg.memory.auto_extract_memories:
        return
    try:
        msgs = build_memory_extraction_prompt(player_msg, ai_reply)
        res = await ollama.chat(msgs, think=False, temperature=0.1)
        raw = res.content.strip()
        start = raw.find("[")
        end = raw.rfind("]")
        if start == -1 or end == -1:
            return
        items = json.loads(raw[start : end + 1])
        if not isinstance(items, list):
            return
        for item in items[:3]:
            cat = item.get("category")
            content = item.get("content", "").strip()
            if cat in VALID_CATEGORIES and content:
                memory_store.add_memory(
                    category=cat,
                    content=content,
                    importance=int(item.get("importance", 3)),
                    tags=str(item.get("tags", "")),
                )
    except Exception:
        pass


async def handle_player_message(
    sender: str,
    message: str,
    game_context: dict[str, Any] | None = None,
    think: bool | None = None,
) -> dict[str, Any]:
    wiki_context = None
    clean_msg = message.strip()

    if clean_msg.lower().startswith("!wiki "):
        topic = clean_msg[6:].strip()
        wiki_context = await wiki_client.lookup(topic)
        clean_msg = f"Wiki bilgisini kullanarak '{topic}' hakkinda arkadasinla konusur gibi 1-2 dogal cumleyle bilgi ver."

    state = memory_store.get_character_state()
    relevant = memory_store.search_memories(
        clean_msg, limit=cfg.memory.retrieved_memories_limit
    )
    recent = memory_store.get_recent_messages(limit=cfg.memory.recent_messages_limit)

    system_prompt = build_system_prompt(
        core=core_personality,
        character_state=state,
        relevant_memories=relevant,
        game_context=game_context,
        wiki_context=wiki_context,
        require_json_action=True,
    )

    llm_messages: list[dict[str, str]] = [{"role": "system", "content": system_prompt}]
    for m in recent:
        llm_messages.append({"role": m["role"], "content": m["content"]})
    llm_messages.append({"role": "user", "content": f"{sender}: {clean_msg}"})

    result = await ollama.chat(llm_messages, think=think, json_mode=True)
    reply, action = parse_reply_and_action(result.content)

    memory_store.log_message("user", sender, message)
    memory_store.log_message("assistant", core_personality.get("name", "Kaya"), reply)

    asyncio.create_task(_extract_memories_background(message, reply))

    return {
        "ai_name": core_personality.get("name", "Kaya"),
        "reply": reply,
        "action": action,
        "wiki_used": wiki_context.get("title") if wiki_context else None,
        "metrics": {
            "model": result.model,
            "tokens_per_sec": result.tokens_per_sec,
            "ttft_ms": result.ttft_ms,
            "total_ms": result.total_ms,
            "eval_tokens": result.eval_tokens,
            "memories_used": len(relevant),
        },
    }


async def handle_game_event(
    event_name: str,
    detail: str,
    game_context: dict[str, Any] | None = None,
) -> dict[str, Any]:
    state = memory_store.get_character_state()
    system_prompt = build_system_prompt(
        core=core_personality,
        character_state=state,
        relevant_memories=[],
        game_context=game_context,
        require_json_action=True,
    )
    prompt = (
        f"[OYUN OLAYI: {event_name}] {detail}. "
        "Kendi inisiyatifinle 1-2 dogal cumle soyle ve gerekiyorsa uygun eylemi sec."
    )
    result = await ollama.chat(
        [
            {"role": "system", "content": system_prompt},
            {"role": "user", "content": prompt},
        ],
        think=False,
        json_mode=True,
    )
    reply, action = parse_reply_and_action(result.content)
    memory_store.log_message("assistant", core_personality.get("name", "Kaya"), reply)
    return {
        "ai_name": core_personality.get("name", "Kaya"),
        "reply": reply,
        "action": action,
    }


@app.get("/health")
async def health() -> dict[str, Any]:
    ollama_status = await ollama.check_health()
    return {
        "status": "ok" if ollama_status.get("ollama_reachable") else "degraded",
        "ai_name": core_personality.get("name", "Kaya"),
        "ollama": ollama_status,
    }


@app.get("/wiki")
async def wiki_lookup(q: str) -> dict[str, Any]:
    res = await wiki_client.lookup(q)
    return res or {"error": "Bulunamadi", "query": q}


@app.post("/chat")
async def chat_endpoint(req: ChatRequest) -> dict[str, Any]:
    return await handle_player_message(
        sender=req.sender,
        message=req.message,
        game_context=req.game_context,
        think=req.think,
    )


@app.get("/memory")
async def list_memories(category: str | None = None, limit: int = 30) -> dict[str, Any]:
    return {
        "character_state": memory_store.get_character_state(),
        "memories": memory_store.list_memories(category=category, limit=limit),
    }


@app.post("/memory")
async def create_memory(req: MemoryCreateRequest) -> dict[str, Any]:
    mem_id = memory_store.add_memory(
        category=req.category,
        content=req.content,
        importance=req.importance,
        tags=req.tags,
    )
    return {"id": mem_id, "status": "saved"}


@app.websocket("/ws/minecraft")
async def minecraft_ws(ws: WebSocket) -> None:
    await ws.accept()
    try:
        while True:
            raw = await ws.receive_text()
            data = json.loads(raw)
            msg_type = data.get("type")

            if msg_type == "ping":
                await ws.send_json({"type": "pong"})
            elif msg_type == "player_chat":
                resp = await handle_player_message(
                    sender=data.get("sender", "Oyuncu"),
                    message=data.get("message", ""),
                    game_context=data.get("game_context"),
                )
                await ws.send_json({"type": "ai_chat", **resp})
            elif msg_type == "game_event":
                resp = await handle_game_event(
                    event_name=data.get("event", "unknown"),
                    detail=data.get("detail", ""),
                    game_context=data.get("game_context"),
                )
                await ws.send_json({"type": "ai_chat", **resp})
            else:
                await ws.send_json({"type": "error", "detail": f"Bilinmeyen mesaj tipi: {msg_type}"})
    except WebSocketDisconnect:
        pass
