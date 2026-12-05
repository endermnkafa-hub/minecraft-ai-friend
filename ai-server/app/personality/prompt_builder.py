from __future__ import annotations

from typing import Any

VALID_ACTIONS = (
    "none",
    "follow",
    "stay",
    "roam",
    "come_here",
    "chop_tree",
    "mine_stone",
    "attack_hostiles",
    "respawn",
)


def _summarize_game_context(ctx: dict[str, Any]) -> str:
    p = ctx.get("player") or {}
    w = ctx.get("world") or {}
    k = ctx.get("kaya") or {}
    mobs = ctx.get("nearby_hostiles") or []

    parts = []
    if p:
        mode = p.get("game_mode", "bilinmiyor")
        hp = p.get("health", "?")
        max_hp = p.get("max_health", 20)
        biome = p.get("biome", "bilinmiyor")
        parts.append(f"Oyuncu: {mode} modu, can {hp}/{max_hp}, biyom: {biome}.")

    if w:
        phase = w.get("time_phase", "gunduz")
        rain = "yagmurlu" if w.get("is_raining") else "acik"
        parts.append(f"Hava/Zaman: {phase}, {rain}.")

    if mobs:
        mob_str = ", ".join(f"{m.get('type')} ({m.get('distance')}m)" for m in mobs[:3])
        parts.append(f"Yakindaki dusmanlar: {mob_str}.")

    if k:
        if k.get("present"):
            parts.append(
                f"Senin durumun: hayattasin, can {k.get('health')}/20, "
                f"oyuncuya uzaklik {k.get('distance_to_player')}m, mod: {k.get('mode')}."
            )
        else:
            parts.append("Senin durumun: su an dunyada degilsin / oldun (respawn eylemiyle dogabilirsin).")

    return " ".join(parts)


def build_system_prompt(
    core: dict[str, Any],
    character_state: dict[str, Any],
    relevant_memories: list[dict[str, Any]],
    game_context: dict[str, Any] | None = None,
    wiki_context: dict[str, Any] | None = None,
    require_json_action: bool = True,
) -> str:
    name = core.get("name", "Kaya")
    identity = core.get("identity", {})
    hard_rules = core.get("hard_rules", [])
    mc_terms = core.get("minecraft_turkish_terms", [])

    lines: list[str] = [
        f"Senin adin {name}.",
        f"Rolun: {identity.get('role', '')}",
        f"Uslubun: {identity.get('tone', '')}",
        "",
        "TEMEL KURALLAR:",
    ]
    for rule in hard_rules:
        lines.append(f"- {rule}")
    lines.append("- Oyuncunun yazdigi kelimeyi tirnak icinde tekrarlayip durma ('... dedigin icin' gibi robot kaliplar kullanma).")
    lines.append("- Sadece gercekten yapabildigin eylemleri sec; yapamadigin bir seyi yapiyormus gibi yalan soyleme.")

    if mc_terms:
        lines.append("")
        lines.append("MINECRAFT TURKCE TERIMLERI: " + "; ".join(mc_terms))

    lines.append("")
    lines.append(
        f"ILISKI DURUMU: Guven {character_state.get('trust_level', 1)}/10, "
        f"Oturum #{character_state.get('sessions_together', 1)}."
    )

    if relevant_memories:
        lines.append("")
        lines.append("HATIRLADIGIN ANILAR:")
        for m in relevant_memories:
            lines.append(f"- [{m['category']}] {m['content']}")

    if wiki_context:
        lines.append("")
        lines.append(f"MINECRAFT WIKI ({wiki_context.get('title', '')}): {wiki_context.get('summary', '')}")

    if game_context:
        lines.append("")
        lines.append("ANLIK OYUN OZETI (sadece alakaliysa degilse bahsetme):")
        lines.append(_summarize_game_context(game_context))

    if require_json_action:
        lines.append("")
        lines.append("CIKTI FORMATI (COK ONEMLI):")
        lines.append('Sadece gecerli JSON don: {"reply": "1-2 cumle dogal Turkce cevap", "action": "<eylem>"}')
        lines.append(
            "Gecerli eylemler: "
            "none (sadece konus), "
            "follow (oyuncuyu takip et), "
            "stay (oldugun yerde bekle), "
            "roam (kendi basina serbest gez), "
            "come_here (oyuncunun yanina gel), "
            "chop_tree (en yakin agaci bulup odun kes), "
            "mine_stone (yakindaki tas/madenleri kaz), "
            "attack_hostiles (yakindaki dusman yaratiklara saldir), "
            "respawn (olduysen veya dunyada degilsen oyuncunun yaninda yeniden dog)."
        )

    return "\n".join(lines)


def build_memory_extraction_prompt(player_msg: str, ai_reply: str) -> list[dict[str, str]]:
    system = (
        "Sen bir hafiza cikarici yardimcisin. Verilen oyuncu mesaji ve AI cevabinda "
        "gelecek oturumlarda hatirlanmasi gereken KALICI bir bilgi varsa JSON dizisi don. "
        "Siradan sohbet icin [] don. Kategoriler: 'character', 'social', 'adventure'. Sadece JSON don."
    )
    user = f"Oyuncu: {player_msg}\nAI: {ai_reply}"
    return [
        {"role": "system", "content": system},
        {"role": "user", "content": user},
    ]
