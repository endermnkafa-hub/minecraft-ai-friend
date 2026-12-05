from pathlib import Path
from app.memory.store import MemoryStore
from app.personality.prompt_builder import build_system_prompt


def test_memory_persistence_and_search(tmp_path: Path) -> None:
    db = tmp_path / "test_memory.db"
    store = MemoryStore(db)

    store.add_memory("adventure", "Ana ussumuzu x:120 z:-45 koordinatina kurduk", importance=5, tags="us,ev")
    store.add_memory("social", "Oyuncu lavdan korkmadigini iddia edip iki kere dustu", importance=4, tags="saka,lav")
    store.add_memory("character", "Karanlik magaralarda mesalesiz yurumeyi sevmiyorum", importance=4, tags="tercih")

    # Yeniden baglanarak kaliciligi dogrula
    store2 = MemoryStore(db)
    found = store2.search_memories("koordinat us nerede", limit=3)
    assert any("x:120" in m["content"] for m in found)

    state = store2.get_character_state()
    assert state["trust_level"] == 1
    store2.update_character_state("trust_level", 3)
    assert store2.get_character_state()["trust_level"] == 3


def test_prompt_builder_includes_rules_and_memories() -> None:
    core = {
        "name": "Kaya",
        "identity": {"role": "Takim arkadasi", "tone": "Dobra"},
        "hard_rules": ["Asla dalkavukluk yapma."],
    }
    prompt = build_system_prompt(
        core=core,
        character_state={"trust_level": 2, "sessions_together": 3},
        relevant_memories=[{"category": "adventure", "content": "Ilk elmasimizi bulduk"}],
    )
    assert "Kaya" in prompt
    assert "Asla dalkavukluk yapma." in prompt
    assert "Ilk elmasimizi bulduk" in prompt
