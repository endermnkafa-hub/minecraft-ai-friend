from __future__ import annotations

from typing import Any

VALID_STEP_ACTIONS = (
    "follow",
    "stay",
    "roam",
    "come_here",
    "respawn",
    "attack_hostiles",
    "hunt",
    "gather",
    "craft",
    "place_block",
    "interact_block",
    "smelt",
    "use_item",
    "equip",
    "give_player",
)


def _summarize_game_context(ctx: dict[str, Any]) -> str:
    p = ctx.get("player") or {}
    w = ctx.get("world") or {}
    k = ctx.get("kaya") or {}
    mobs = ctx.get("nearby_hostiles") or []
    animals = ctx.get("nearby_animals") or []

    parts = []
    if p:
        mode = p.get("game_mode", "?")
        hp = p.get("health", "?")
        max_hp = p.get("max_health", 20)
        biome = p.get("biome", "?")
        parts.append(f"Oyuncu (takim arkadasin): {mode} modu, can {hp}/{max_hp}, biyom: {biome}.")

    if w:
        phase = w.get("time_phase", "gunduz")
        rain = "yagmurlu" if w.get("is_raining") else "acik"
        tree_d = w.get("nearest_tree_dist", -1)
        tree_str = f"en yakin agac {tree_d}m uzakta" if tree_d >= 0 else "24m icinde agac yok"
        useful = w.get("nearby_useful_blocks") or []
        useful_str = f", yakindaki faydali bloklar: {', '.join(useful)}" if useful else ""
        parts.append(f"Zaman/Hava: {phase}, {rain}, {tree_str}{useful_str}.")

    if mobs:
        mob_str = ", ".join(f"{m.get('type')} ({m.get('distance')}m)" for m in mobs[:3])
        parts.append(f"Yakindaki dusmanlar: {mob_str}.")
    if animals:
        anim_str = ", ".join(f"{a.get('type')} ({a.get('distance')}m)" for a in animals[:4])
        parts.append(f"Yakindaki hayvanlar: {anim_str}.")

    if k:
        if k.get("present"):
            inv = k.get("inventory") or {}
            inv_str = ", ".join(f"{name}:{cnt}" for name, cnt in list(inv.items())[:10]) if inv else "su an bos"
            hand = k.get("main_hand") or ""
            hand_str = f"elinde {hand} var" if hand else "eli bos (yumrukla da dovusebilir)"
            parts.append(
                f"Sen (Kaya): hayattasin, can {k.get('health')}/20, uzaklik {k.get('distance_to_player')}m, "
                f"mod: {k.get('mode')}, {hand_str}, envanter: [{inv_str}]."
            )
        else:
            parts.append("Sen (Kaya): su an dunyada degilsin / oldun (respawn adimiyla dogabilirsin).")

    return " ".join(parts)


def build_system_prompt(
    core: dict[str, Any],
    character_state: dict[str, Any],
    relevant_memories: list[dict[str, Any]],
    game_context: dict[str, Any] | None = None,
    wiki_context: dict[str, Any] | None = None,
    learned_rules: list[str] | None = None,
    learned_skills: list[dict[str, Any]] | None = None,
    require_json_action: bool = True,
) -> str:
    name = core.get("name", "Kaya")
    identity = core.get("identity", {})
    hard_rules = core.get("hard_rules", [])

    lines: list[str] = [
        f"Senin adin {name}.",
        f"Rolun: {identity.get('role', '')}",
        f"Uslubun: {identity.get('tone', '')}",
        "",
        "TEMEL KURALLAR:",
    ]
    for rule in hard_rules:
        lines.append(f"- {rule}")
    lines.append("- Oyuncunun yazdigi kelimeyi tirnak icinde tekrarlama; kullanici adini (ornegin Dev) kelime anlamiyla yaratik/dev sanma.")
    lines.append("- Oyuncu tehlikedeyken veya 'zombiye vur / yardim et' dediginde elinde silah olmasa bile hemen attack_hostiles ile yumrukla yardima kos; bahane uretme.")
    lines.append("- Madencilik veya craft isterse gercek envanterine bakip dogru Minecraft sirasiyla plan kur (odun -> tahta -> cubuk -> kazma/kilic).")
    lines.append("- Yapamadigin bir seyi yapiyormus gibi asla yalan soyleme.")

    if learned_rules:
        lines.append("")
        lines.append("OYUNCUDAN VE DENEYIMDEN OGRENDIGIN KURALLAR (BUNLARA UY):")
        for r in learned_rules:
            lines.append(f"- {r}")

    if relevant_memories:
        lines.append("")
        lines.append("HATIRLADIGIN ANILAR:")
        for m in relevant_memories:
            lines.append(f"- [{m['category']}] {m['content']}")

    if learned_skills:
        lines.append("")
        lines.append("DAHA ONCE BASARILI OLDUGUN BECERILER:")
        for s in learned_skills[:5]:
            lines.append(f"- {s['name']}: {s['description']}")

    if wiki_context:
        lines.append("")
        lines.append(f"MINECRAFT WIKI ({wiki_context.get('title', '')}): {wiki_context.get('summary', '')}")

    if game_context:
        lines.append("")
        lines.append("ANLIK OYUN OZETI (sadece alakaliysa bahset):")
        lines.append(_summarize_game_context(game_context))

    if require_json_action:
        lines.append("")
        lines.append("CIKTI FORMATI (SADECE GECERLI JSON DON):")
        lines.append('{"reply": "1-2 cumle dogal Turkce cevap (sessiz kalacaksan bos string)", "steps": [ ... ]}')
        lines.append("Sadece sohbet ediyorsan steps bos dizi [] olsun. Bir gorev yapacaksan atomik adimlari sirayla yaz (en fazla 6 adim):")
        lines.append('- {"action": "gather", "target": "logs|stone|iron_ore|coal_ore|dirt|<blok_id>", "count": 4}')
        lines.append('- {"action": "hunt", "target": "sheep|cow|pig|chicken|zombie|<canli_id>", "count": 1} (yun veya et icin hayvan/mob avla)')
        lines.append('- {"action": "craft", "item": "oak_planks|stick|wooden_sword|wooden_pickaxe|stone_pickaxe|crafting_table|torch|<esya_id>", "count": 1}')
        lines.append('- {"action": "place_block", "item": "dirt|cobblestone|crafting_table|torch|<blok_id>", "dx": 1, "dy": 0, "dz": 0}')
        lines.append('- {"action": "interact_block", "target": "furnace|door|lever|button|chest|crafting_table|<blok_id>"}')
        lines.append('- {"action": "smelt", "item": "raw_iron|cobblestone|beef|<esya_id>", "fuel": "coal|oak_planks|oak_log"}')
        lines.append('- {"action": "use_item", "item": "<esya_id>"}')
        lines.append('- {"action": "equip", "item": "<esya_id>"}')
        lines.append('- {"action": "give_player", "item": "<esya_id>", "count": 1}')
        lines.append('- {"action": "attack_hostiles"} | {"action": "follow"} | {"action": "stay"} | {"action": "roam"} | {"action": "come_here"} | {"action": "respawn"}')

    return "\n".join(lines)


def build_memory_extraction_prompt(player_msg: str, ai_reply: str) -> list[dict[str, str]]:
    system = (
        "Oyuncu mesaji ve AI cevabinda gelecekte hatirlanmasi gereken KALICI bir bilgi veya "
        "oyuncunun 'yapma/bunu sevmiyorum' seklinde verdigi bir kural varsa JSON don. "
        'Format: {"memories": [{"category": "adventure|social|character", "content": "...", "importance": 3}], "rules": ["..."]}. '
        'Siradan sohbet icin {"memories": [], "rules": []} don.'
    )
    user = f"Oyuncu: {player_msg}\nAI: {ai_reply}"
    return [
        {"role": "system", "content": system},
        {"role": "user", "content": user},
    ]
