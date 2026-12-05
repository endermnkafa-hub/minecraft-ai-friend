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
    VALID_STEP_ACTIONS,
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

app = FastAPI(title="Minecraft AI Friend Server", version="0.6.0")


class ChatRequest(BaseModel):
    sender: str = "Oyuncu"
    message: str
    game_context: dict[str, Any] | None = None
    think: bool | None = None


def parse_reply_and_steps(raw_text: str) -> tuple[str, list[dict[str, Any]]]:
    text = raw_text.strip()
    start = text.find("{")
    end = text.rfind("}")
    if start != -1 and end != -1 and end > start:
        try:
            obj = json.loads(text[start : end + 1])
            reply = str(obj.get("reply") or "").strip()
            raw_steps = obj.get("steps") or []
            clean_steps: list[dict[str, Any]] = []
            if isinstance(raw_steps, list):
                for s in raw_steps[:6]:
                    if isinstance(s, dict):
                        act = str(s.get("action") or "").strip().lower()
                        if act in VALID_STEP_ACTIONS:
                            s["action"] = act
                            clean_steps.append(s)
            return reply, clean_steps
        except Exception:
            pass
    return text, []


async def _extract_memories_background(player_msg: str, ai_reply: str) -> None:
    if not cfg.memory.auto_extract_memories or not ai_reply:
        return
    try:
        msgs = build_memory_extraction_prompt(player_msg, ai_reply)
        res = await ollama.chat(msgs, think=False, temperature=0.1, json_mode=True)
        raw = res.content.strip()
        start = raw.find("{")
        end = raw.rfind("}")
        if start == -1 or end == -1:
            return
        data = json.loads(raw[start : end + 1])
        for item in (data.get("memories") or [])[:3]:
            cat = item.get("category")
            content = str(item.get("content") or "").strip()
            if cat in VALID_CATEGORIES and content:
                memory_store.add_memory(cat, content, int(item.get("importance", 3)))
        for rule in (data.get("rules") or [])[:2]:
            if isinstance(rule, str) and rule.strip():
                memory_store.add_learned_rule(rule.strip())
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
    relevant = memory_store.search_memories(clean_msg, limit=cfg.memory.retrieved_memories_limit)
    recent = memory_store.get_recent_messages(limit=cfg.memory.recent_messages_limit)
    rules = memory_store.list_learned_rules()
    skills = memory_store.list_skills()

    system_prompt = build_system_prompt(
        core=core_personality,
        character_state=state,
        relevant_memories=relevant,
        game_context=game_context,
        wiki_context=wiki_context,
        learned_rules=rules,
        learned_skills=skills,
        require_json_action=True,
    )

    llm_messages: list[dict[str, str]] = [{"role": "system", "content": system_prompt}]
    for m in recent:
        llm_messages.append({"role": m["role"], "content": m["content"]})
    # Kullanici adi "Dev" gibi kelimelerle karismasin diye sabit "Oyuncu:" etiketi kullan
    llm_messages.append({"role": "user", "content": f"Oyuncu: {clean_msg}"})

    result = await ollama.chat(llm_messages, think=think, json_mode=True)
    reply, steps = parse_reply_and_steps(result.content)

    memory_store.log_message("user", sender, message)
    if reply:
        memory_store.log_message("assistant", core_personality.get("name", "Kaya"), reply)

    asyncio.create_task(_extract_memories_background(message, reply))

    return {
        "ai_name": core_personality.get("name", "Kaya"),
        "reply": reply,
        "steps": steps,
        "metrics": {
            "model": result.model,
            "tokens_per_sec": result.tokens_per_sec,
            "total_ms": result.total_ms,
        },
    }


async def handle_game_event(
    event_name: str,
    detail: str,
    game_context: dict[str, Any] | None = None,
) -> dict[str, Any]:
    state = memory_store.get_character_state()
    rules = memory_store.list_learned_rules()
    system_prompt = build_system_prompt(
        core=core_personality,
        character_state=state,
        relevant_memories=[],
        game_context=game_context,
        learned_rules=rules,
        require_json_action=True,
    )
    prompt = (
        f"[OYUN OLAYI: {event_name}] {detail}. "
        "Kendi inisiyatifinle 1-2 dogal cumle soyle ve gerekiyorsa uygun adimlari sec."
    )
    result = await ollama.chat(
        [{"role": "system", "content": system_prompt}, {"role": "user", "content": prompt}],
        think=False,
        json_mode=True,
    )
    reply, steps = parse_reply_and_steps(result.content)
    if reply:
        memory_store.log_message("assistant", core_personality.get("name", "Kaya"), reply)
    return {"ai_name": core_personality.get("name", "Kaya"), "reply": reply, "steps": steps}


async def handle_autonomy_tick(game_context: dict[str, Any] | None = None) -> dict[str, Any]:
    """Kaya'nin oyuncu hicbir sey yazmadan kendi kendine dusunup karar verdigi otonom dongu."""
    state = memory_store.get_character_state()
    rules = memory_store.list_learned_rules()
    system_prompt = build_system_prompt(
        core=core_personality,
        character_state=state,
        relevant_memories=[],
        game_context=game_context,
        learned_rules=rules,
        require_json_action=True,
    )
    prompt = (
        "[OTONOM KARAR ANI] Oyuncu bir suredir bir sey yazmadi. "
        "Kendi envanterine, yakindaki tehlikelere ve zamana bak. "
        "Eger yapacak mantikli bir seyin varsa (ornegin elinde silah/alet yoksa odun toplayip tahta/kilic yapmak, "
        "yakinda dusman varsa saldirmak veya kisa bir fikir/yorum soylemek) adimini sec ve en fazla 1 kisa cumle yaz. "
        'Eger su an her sey yolundaysa ve gevezelik etmeye gerek yoksa {"reply": "", "steps": []} don.'
    )
    result = await ollama.chat(
        [{"role": "system", "content": system_prompt}, {"role": "user", "content": prompt}],
        think=False,
        json_mode=True,
    )
    reply, steps = parse_reply_and_steps(result.content)
    if reply:
        memory_store.log_message("assistant", core_personality.get("name", "Kaya"), reply)
    return {"ai_name": core_personality.get("name", "Kaya"), "reply": reply, "steps": steps}


@app.get("/health")
async def health() -> dict[str, Any]:
    ollama_status = await ollama.check_health()
    return {
        "status": "ok" if ollama_status.get("ollama_reachable") else "degraded",
        "ai_name": core_personality.get("name", "Kaya"),
        "ollama": ollama_status,
    }


@app.get("/memory")
async def list_memories(category: str | None = None, limit: int = 30) -> dict[str, Any]:
    return {
        "character_state": memory_store.get_character_state(),
        "learned_rules": memory_store.list_learned_rules(),
        "learned_skills": memory_store.list_skills(),
        "memories": memory_store.list_memories(category=category, limit=limit),
    }


@app.websocket("/ws/minecraft")
async def minecraft_ws(ws: WebSocket) -> None:
    await ws.accept()
    try:
        while True:
            raw = await ws.receive_text()
            try:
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
                elif msg_type == "autonomy_tick":
                    resp = await handle_autonomy_tick(game_context=data.get("game_context"))
                    if resp.get("reply") or resp.get("steps"):
                        await ws.send_json({"type": "ai_chat", **resp})
                elif msg_type == "action_result":
                    ok = bool(data.get("success", False))
                    detail = str(data.get("detail") or "")
                    if not ok and detail:
                        resp = await handle_game_event(
                            event_name="action_failed",
                            detail=f"Yaptigin eylem basarisiz oldu: {detail}. Bunu durustce soyle ve gerekiyorsa baska plan yap.",
                            game_context=data.get("game_context"),
                        )
                        await ws.send_json({"type": "ai_chat", **resp})
                else:
                    await ws.send_json({"type": "error", "detail": f"Bilinmeyen mesaj tipi: {msg_type}"})
            except WebSocketDisconnect:
                raise
            except Exception as exc:
                print(f"[WS HATA] {exc}")
    except WebSocketDisconnect:
        pass
