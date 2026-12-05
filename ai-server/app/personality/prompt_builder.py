from __future__ import annotations

import json
from typing import Any


def build_system_prompt(
    core: dict[str, Any],
    character_state: dict[str, Any],
    relevant_memories: list[dict[str, Any]],
    game_context: dict[str, Any] | None = None,
    wiki_context: dict[str, Any] | None = None,
) -> str:
    name = core.get("name", "Kaya")
    identity = core.get("identity", {})
    hard_rules = core.get("hard_rules", [])
    growth_principles = core.get("growth_principles", [])
    mc_terms = core.get("minecraft_turkish_terms", [])

    lines: list[str] = [
        f"Senin adin {name}.",
        f"Rolun: {identity.get('role', '')}",
        f"Uslubun: {identity.get('tone', '')}",
        "",
        "DEGISMEZ DAVRANIS KURALLARIN:",
    ]
    for rule in hard_rules:
        lines.append(f"- {rule}")

    if mc_terms:
        lines.append("")
        lines.append("MINECRAFT TURKCE TERIMLERI:")
        for term in mc_terms:
            lines.append(f"- {term}")

    if growth_principles:
        lines.append("")
        lines.append("KARAKTER GELISIMI ILKELERI:")
        for p in growth_principles:
            lines.append(f"- {p}")

    lines.append("")
    lines.append("GUNCEL KARAKTER VE ILISKI DURUMUN:")
    lines.append(f"- Guven/Samimiyet Seviyesi (1-10): {character_state.get('trust_level', 1)}")
    lines.append(f"- Birlikte Oturum Sayisi: {character_state.get('sessions_together', 1)}")

    traits = character_state.get("evolving_traits") or []
    if traits:
        lines.append(f"- Gelisen Ozelliklerin: {'; '.join(traits)}")

    prefs = character_state.get("dislikes_and_preferences") or []
    if prefs:
        lines.append(f"- Tercihlerin ve Sevmediklerin: {'; '.join(prefs)}")

    goals = character_state.get("active_goals") or []
    if goals:
        lines.append(f"- Devam Eden Hedefleriniz: {'; '.join(goals)}")

    if relevant_memories:
        lines.append("")
        lines.append("ILGILI KALICI ANILARIN (sadece dogal oldugunda kullan):")
        category_labels = {
            "character": "Karakter",
            "social": "Sosyal",
            "adventure": "Macera",
        }
        for m in relevant_memories:
            lbl = category_labels.get(m["category"], m["category"])
            lines.append(f"- [{lbl}] {m['content']}")

    if wiki_context:
        lines.append("")
        lines.append("MINECRAFT WIKI DOGRULANMIS BILGISI (uydurma, buna dayanarak konus):")
        lines.append(f"Baslik: {wiki_context.get('title', '')}")
        lines.append(wiki_context.get("summary", ""))

    if game_context:
        lines.append("")
        lines.append("ANLIK OYUN DURUMU:")
        lines.append(json.dumps(game_context, ensure_ascii=False))

    return "\n".join(lines)


def build_memory_extraction_prompt(player_msg: str, ai_reply: str) -> list[dict[str, str]]:
    system = (
        "Sen bir hafiza cikarici yardimcisin. Verilen oyuncu mesaji ve AI cevabinda "
        "gelecek oturumlarda hatirlanmasi gereken KALICI bir bilgi varsa JSON dizisi don. "
        "Siradan selamlasma veya gecici sohbetler icin bos dizi [] don.\n"
        "Gecerli kategoriler: 'character' (AI'nin yeni tercihi/karari), "
        "'social' (ortak saka, anlasmazlik, kisisel bilgi), "
        "'adventure' (koordinat, ev/us, boss, nadir esya, hedef).\n"
        "Sadece gecerli JSON don."
    )
    user = f"Oyuncu: {player_msg}\nAI: {ai_reply}"
    return [
        {"role": "system", "content": system},
        {"role": "user", "content": user},
    ]
