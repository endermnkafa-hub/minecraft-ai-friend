"""RTX 5070 12 GB gercek performans testi (Minecraft + YouTube + Ollama ayni anda acikken calistir)."""
import asyncio
import subprocess
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from app.config import load_config, load_core_personality
from app.llm.ollama_client import OllamaClient
from app.personality.prompt_builder import build_system_prompt


def get_gpu_vram() -> str:
    try:
        out = subprocess.check_output(
            [
                "nvidia-smi",
                "--query-gpu=name,memory.used,memory.total,utilization.gpu",
                "--format=csv,noheader,nounits",
            ],
            text=True,
        ).strip()
        return out
    except Exception as exc:
        return f"nvidia-smi okunamadi: {exc}"


PROMPTS = [
    "Selam, birazdan madene inecegiz. Sence yanima ne alayim?",
    "Bence hic mesale almadan direkt derin magaraya atlayalim, ne dersin?",
    "Gece oluyor ve evden bayagi uzaktayiz, ne yapalim?",
    "Az once creeper yuzunden esyalarimin yarisini kaybettim.",
    "Yarin ejderhaya hazirlanmak icin kisa bir plan oner.",
]


async def run_suite(client: OllamaClient, system_prompt: str, think: bool) -> None:
    mode_label = "THINK=TRUE" if think else "THINK=FALSE (Hizli Sohbet)"
    print(f"\n================ {mode_label} ================")
    print("Baslangic GPU:", get_gpu_vram())

    tok_speeds = []
    totals = []
    for idx, p in enumerate(PROMPTS, 1):
        res = await client.chat(
            [
                {"role": "system", "content": system_prompt},
                {"role": "user", "content": p},
            ],
            think=think,
        )
        tok_speeds.append(res.tokens_per_sec)
        totals.append(res.total_ms)
        print(f"\n[{idx}/{len(PROMPTS)}] Soru: {p}")
        print(f"Cevap: {res.content}")
        print(
            f"Olcum -> {res.tokens_per_sec} tok/s | TTFT: {res.ttft_ms} ms | "
            f"Toplam: {res.total_ms} ms | Token: {res.eval_tokens}"
        )

    print("\nBitis GPU:", get_gpu_vram())
    avg_tok = sum(tok_speeds) / len(tok_speeds)
    avg_ms = sum(totals) / len(totals)
    print(f"ORTALAMA ({mode_label}): {avg_tok:.2f} tok/s | Ortalama sure: {avg_ms:.0f} ms")


async def main() -> None:
    cfg = load_config()
    core = load_core_personality(cfg.personality.core_path)
    client = OllamaClient(cfg.ollama)

    health = await client.check_health()
    if not health.get("ollama_reachable"):
        print("HATA: Ollama erisilemiyor.")
        return

    sys_prompt = build_system_prompt(core, {"trust_level": 1, "sessions_together": 1}, [])
    print(f"Model: {cfg.ollama.model} | num_ctx: {cfg.ollama.num_ctx}")
    await run_suite(client, sys_prompt, think=False)


if __name__ == "__main__":
    asyncio.run(main())
