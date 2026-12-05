from __future__ import annotations

import json
import re
import sqlite3
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

VALID_CATEGORIES = ("character", "social", "adventure")


def _utc_now() -> str:
    return datetime.now(timezone.utc).isoformat(timespec="seconds")


class MemoryStore:
    """SQLite + FTS5 tabanli kalici hafiza, beceri kutuphanesi ve ogrenilmis kurallar."""

    def __init__(self, db_path: str | Path) -> None:
        self.db_path = Path(db_path)
        self.db_path.parent.mkdir(parents=True, exist_ok=True)
        self._init_db()

    def _connect(self) -> sqlite3.Connection:
        conn = sqlite3.connect(self.db_path)
        conn.row_factory = sqlite3.Row
        return conn

    def _init_db(self) -> None:
        with self._connect() as conn:
            conn.executescript(
                """
                PRAGMA journal_mode=WAL;

                CREATE TABLE IF NOT EXISTS messages (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    role TEXT NOT NULL,
                    sender TEXT NOT NULL,
                    content TEXT NOT NULL,
                    created_at TEXT NOT NULL
                );

                CREATE TABLE IF NOT EXISTS memories (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    category TEXT NOT NULL CHECK(category IN ('character', 'social', 'adventure')),
                    content TEXT NOT NULL,
                    importance INTEGER NOT NULL DEFAULT 3 CHECK(importance BETWEEN 1 AND 5),
                    tags TEXT NOT NULL DEFAULT '',
                    created_at TEXT NOT NULL
                );

                CREATE VIRTUAL TABLE IF NOT EXISTS memories_fts USING fts5(
                    content,
                    tags,
                    content='memories',
                    content_rowid='id'
                );

                CREATE TRIGGER IF NOT EXISTS memories_ai AFTER INSERT ON memories BEGIN
                    INSERT INTO memories_fts(rowid, content, tags)
                    VALUES (new.id, new.content, new.tags);
                END;

                CREATE TRIGGER IF NOT EXISTS memories_ad AFTER DELETE ON memories BEGIN
                    INSERT INTO memories_fts(memories_fts, rowid, content, tags)
                    VALUES ('delete', old.id, old.content, old.tags);
                END;

                CREATE TRIGGER IF NOT EXISTS memories_au AFTER UPDATE ON memories BEGIN
                    INSERT INTO memories_fts(memories_fts, rowid, content, tags)
                    VALUES ('delete', old.id, old.content, old.tags);
                    INSERT INTO memories_fts(rowid, content, tags)
                    VALUES (new.id, new.content, new.tags);
                END;

                CREATE TABLE IF NOT EXISTS character_state (
                    key TEXT PRIMARY KEY,
                    value_json TEXT NOT NULL,
                    updated_at TEXT NOT NULL
                );

                CREATE TABLE IF NOT EXISTS learned_skills (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    name TEXT UNIQUE NOT NULL,
                    description TEXT NOT NULL,
                    steps_json TEXT NOT NULL,
                    success_count INTEGER NOT NULL DEFAULT 1,
                    updated_at TEXT NOT NULL
                );

                CREATE TABLE IF NOT EXISTS learned_rules (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    rule_text TEXT UNIQUE NOT NULL,
                    created_at TEXT NOT NULL
                );
                """
            )
            self._ensure_default_character_state(conn)

    def _ensure_default_character_state(self, conn: sqlite3.Connection) -> None:
        defaults: dict[str, Any] = {
            "trust_level": 1,
            "sessions_together": 1,
            "evolving_traits": ["Dunyayi ve oyuncunun oyun tarzini taniyor."],
            "dislikes_and_preferences": [],
            "active_goals": [],
        }
        now = _utc_now()
        for k, v in defaults.items():
            conn.execute(
                "INSERT OR IGNORE INTO character_state (key, value_json, updated_at) VALUES (?, ?, ?)",
                (k, json.dumps(v, ensure_ascii=False), now),
            )

    def log_message(self, role: str, sender: str, content: str) -> int:
        with self._connect() as conn:
            cur = conn.execute(
                "INSERT INTO messages (role, sender, content, created_at) VALUES (?, ?, ?, ?)",
                (role, sender, content, _utc_now()),
            )
            return int(cur.lastrowid)

    def get_recent_messages(self, limit: int = 10) -> list[dict[str, Any]]:
        with self._connect() as conn:
            rows = conn.execute(
                "SELECT id, role, sender, content, created_at FROM messages ORDER BY id DESC LIMIT ?",
                (limit,),
            ).fetchall()
        return [dict(r) for r in reversed(rows)]

    def add_memory(self, category: str, content: str, importance: int = 3, tags: str = "") -> int:
        if category not in VALID_CATEGORIES:
            raise ValueError(f"Gecersiz kategori: {category}")
        importance = max(1, min(5, int(importance)))
        cleaned = content.strip()
        if not cleaned:
            raise ValueError("Hafiza icerigi bos olamaz.")
        with self._connect() as conn:
            existing = conn.execute(
                "SELECT id FROM memories WHERE category = ? AND lower(content) = lower(?)",
                (category, cleaned),
            ).fetchone()
            if existing:
                return int(existing["id"])
            cur = conn.execute(
                "INSERT INTO memories (category, content, importance, tags, created_at) VALUES (?, ?, ?, ?, ?)",
                (category, cleaned, importance, tags.strip(), _utc_now()),
            )
            return int(cur.lastrowid)

    def search_memories(self, query: str, limit: int = 5) -> list[dict[str, Any]]:
        tokens = [t for t in re.findall(r"[0-9A-Za-zçğıöşüÇĞİÖŞÜ_]+", query) if len(t) >= 3]
        results: list[dict[str, Any]] = []
        seen_ids: set[int] = set()
        with self._connect() as conn:
            if tokens:
                fts_query = " OR ".join(f'"{t}"*' for t in tokens[:8])
                try:
                    rows = conn.execute(
                        """
                        SELECT m.id, m.category, m.content, m.importance, m.tags, m.created_at
                        FROM memories_fts f
                        JOIN memories m ON m.id = f.rowid
                        WHERE memories_fts MATCH ?
                        ORDER BY m.importance DESC, m.id DESC
                        LIMIT ?
                        """,
                        (fts_query, limit),
                    ).fetchall()
                    for r in rows:
                        d = dict(r)
                        results.append(d)
                        seen_ids.add(d["id"])
                except sqlite3.OperationalError:
                    pass
            if len(results) < limit:
                rows = conn.execute(
                    "SELECT id, category, content, importance, tags, created_at FROM memories ORDER BY importance DESC, id DESC LIMIT ?",
                    (limit + len(seen_ids),),
                ).fetchall()
                for r in rows:
                    if r["id"] not in seen_ids:
                        results.append(dict(r))
                        seen_ids.add(r["id"])
                    if len(results) >= limit:
                        break
        return results

    def list_memories(self, category: str | None = None, limit: int = 50) -> list[dict[str, Any]]:
        with self._connect() as conn:
            if category:
                rows = conn.execute(
                    "SELECT id, category, content, importance, tags, created_at FROM memories WHERE category = ? ORDER BY importance DESC, id DESC LIMIT ?",
                    (category, limit),
                ).fetchall()
            else:
                rows = conn.execute(
                    "SELECT id, category, content, importance, tags, created_at FROM memories ORDER BY importance DESC, id DESC LIMIT ?",
                    (limit,),
                ).fetchall()
        return [dict(r) for r in rows]

    def save_skill(self, name: str, description: str, steps: list[dict[str, Any]]) -> None:
        with self._connect() as conn:
            conn.execute(
                """
                INSERT INTO learned_skills (name, description, steps_json, success_count, updated_at)
                VALUES (?, ?, ?, 1, ?)
                ON CONFLICT(name) DO UPDATE SET
                    description = excluded.description,
                    steps_json = excluded.steps_json,
                    success_count = learned_skills.success_count + 1,
                    updated_at = excluded.updated_at
                """,
                (name.strip().lower(), description.strip(), json.dumps(steps, ensure_ascii=False), _utc_now()),
            )

    def list_skills(self, limit: int = 10) -> list[dict[str, Any]]:
        with self._connect() as conn:
            rows = conn.execute(
                "SELECT name, description, steps_json, success_count FROM learned_skills ORDER BY success_count DESC, id DESC LIMIT ?",
                (limit,),
            ).fetchall()
        out = []
        for r in rows:
            d = dict(r)
            d["steps"] = json.loads(d.pop("steps_json"))
            out.append(d)
        return out

    def add_learned_rule(self, rule_text: str) -> None:
        cleaned = rule_text.strip()
        if not cleaned:
            return
        with self._connect() as conn:
            conn.execute(
                "INSERT OR IGNORE INTO learned_rules (rule_text, created_at) VALUES (?, ?)",
                (cleaned, _utc_now()),
            )

    def list_learned_rules(self, limit: int = 12) -> list[str]:
        with self._connect() as conn:
            rows = conn.execute(
                "SELECT rule_text FROM learned_rules ORDER BY id DESC LIMIT ?",
                (limit,),
            ).fetchall()
        return [r["rule_text"] for r in rows]

    def get_character_state(self) -> dict[str, Any]:
        with self._connect() as conn:
            rows = conn.execute("SELECT key, value_json FROM character_state").fetchall()
        return {r["key"]: json.loads(r["value_json"]) for r in rows}

    def update_character_state(self, key: str, value: Any) -> None:
        with self._connect() as conn:
            conn.execute(
                """
                INSERT INTO character_state (key, value_json, updated_at)
                VALUES (?, ?, ?)
                ON CONFLICT(key) DO UPDATE SET
                    value_json = excluded.value_json,
                    updated_at = excluded.updated_at
                """,
                (key, json.dumps(value, ensure_ascii=False), _utc_now()),
            )
