from __future__ import annotations

import sqlite3
from datetime import datetime, timezone
from pathlib import Path
from typing import Any
import httpx

WIKI_API_URL = "https://minecraft.wiki/api.php"
USER_AGENT = "MinecraftAiFriend/0.1 (local singleplayer companion)"


class WikiResearchClient:
    """Minecraft Wiki (MediaWiki API) uzerinden kaynakli arama + SQLite onbellek."""

    def __init__(self, db_path: str | Path) -> None:
        self.db_path = Path(db_path)
        self.db_path.parent.mkdir(parents=True, exist_ok=True)
        self._init_table()

    def _connect(self) -> sqlite3.Connection:
        conn = sqlite3.connect(self.db_path)
        conn.row_factory = sqlite3.Row
        return conn

    def _init_table(self) -> None:
        with self._connect() as conn:
            conn.execute(
                """
                CREATE TABLE IF NOT EXISTS wiki_cache (
                    query TEXT PRIMARY KEY,
                    title TEXT NOT NULL,
                    summary TEXT NOT NULL,
                    url TEXT NOT NULL,
                    fetched_at TEXT NOT NULL
                )
                """
            )

    def _get_cached(self, query: str) -> dict[str, str] | None:
        key = query.strip().lower()
        with self._connect() as conn:
            row = conn.execute(
                "SELECT title, summary, url FROM wiki_cache WHERE query = ?",
                (key,),
            ).fetchone()
        return dict(row) if row else None

    def _save_cache(self, query: str, title: str, summary: str, url: str) -> None:
        key = query.strip().lower()
        now = datetime.now(timezone.utc).isoformat(timespec="seconds")
        with self._connect() as conn:
            conn.execute(
                """
                INSERT OR REPLACE INTO wiki_cache (query, title, summary, url, fetched_at)
                VALUES (?, ?, ?, ?, ?)
                """,
                (key, title, summary, url, now),
            )

    async def lookup(self, query: str, max_chars: int = 900) -> dict[str, Any] | None:
        cleaned = query.strip()
        if not cleaned:
            return None

        cached = self._get_cached(cleaned)
        if cached:
            return {**cached, "cached": True}

        headers = {"User-Agent": USER_AGENT}
        try:
            async with httpx.AsyncClient(timeout=8.0, headers=headers) as client:
                search_resp = await client.get(
                    WIKI_API_URL,
                    params={
                        "action": "query",
                        "list": "search",
                        "srsearch": cleaned,
                        "srlimit": 1,
                        "format": "json",
                    },
                )
                search_resp.raise_for_status()
                hits = search_resp.json().get("query", {}).get("search", [])
                if not hits:
                    return None

                title = hits[0]["title"]
                extract_resp = await client.get(
                    WIKI_API_URL,
                    params={
                        "action": "query",
                        "prop": "extracts",
                        "exintro": 1,
                        "explaintext": 1,
                        "redirects": 1,
                        "titles": title,
                        "format": "json",
                    },
                )
                extract_resp.raise_for_status()
                pages = extract_resp.json().get("query", {}).get("pages", {})
                page = next(iter(pages.values()), {})
                extract = (page.get("extract") or "").strip()
                if not extract:
                    return None

                summary = extract[:max_chars].strip()
                url = f"https://minecraft.wiki/w/{title.replace(' ', '_')}"
                self._save_cache(cleaned, title, summary, url)
                return {"title": title, "summary": summary, "url": url, "cached": False}
        except Exception:
            return None
