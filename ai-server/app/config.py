from pathlib import Path
from typing import Any
import yaml
from pydantic import BaseModel


class ServerConfig(BaseModel):
    host: str = "127.0.0.1"
    port: int = 8765


class OllamaConfig(BaseModel):
    base_url: str = "http://127.0.0.1:11434"
    model: str = "gemma4:12b"
    num_ctx: int = 8192
    temperature: float = 0.65
    top_p: float = 0.9
    repeat_penalty: float = 1.15
    keep_alive: str = "10m"
    timeout_seconds: int = 90
    think_in_chat: bool = False


class MemoryConfig(BaseModel):
    db_path: str = "data/memory.db"
    recent_messages_limit: int = 10
    retrieved_memories_limit: int = 5
    auto_extract_memories: bool = True


class PersonalityConfig(BaseModel):
    core_path: str = "personality/core.yaml"


class AppConfig(BaseModel):
    server: ServerConfig = ServerConfig()
    ollama: OllamaConfig = OllamaConfig()
    memory: MemoryConfig = MemoryConfig()
    personality: PersonalityConfig = PersonalityConfig()


def get_base_dir() -> Path:
    return Path(__file__).resolve().parent.parent


def load_config(config_path: str | Path | None = None) -> AppConfig:
    base = get_base_dir()
    path = Path(config_path) if config_path else base / "config.yaml"
    if not path.exists():
        return AppConfig()
    with open(path, "r", encoding="utf-8") as f:
        raw: dict[str, Any] = yaml.safe_load(f) or {}
    return AppConfig(**raw)


def load_core_personality(core_path: str | Path) -> dict[str, Any]:
    path = Path(core_path)
    if not path.is_absolute():
        path = get_base_dir() / path
    with open(path, "r", encoding="utf-8") as f:
        return yaml.safe_load(f) or {}
