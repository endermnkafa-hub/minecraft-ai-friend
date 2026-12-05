"""AI arkadasinla dogrudan terminalden sohbet et ve kalici hafizayi test et."""
import asyncio
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from app.main import handle_player_message, memory_store, ollama, core_personality


async def main() -> None:
    health = await ollama.check_health()
    if not health.get("ollama_reachable"):
        print("HATA: Ollama calismiyor gibi gorunuyor (http://127.0.0.1:11434).")
        return
    if not health.get("model_installed"):
        print(f"UYARI: '{health['configured_model']}' modeli henuz inmemis olabilir.")

    ai_name = core_personality.get("name", "Kaya")
    print(f"=== {ai_name} ile Terminal Test Sohbeti ===")
    print("Cikmak icin 'cik' yaz. Hafizayi gormek icin '/hafiza' yaz.\n")

    while True:
        user_msg = input("Sen: ").strip()
        if not user_msg:
            continue
        if user_msg.lower() in ("cik", "exit", "quit"):
            break
        if user_msg.lower() == "/hafiza":
            mems = memory_store.list_memories(limit=15)
            print(f"\n--- Kayitli Hafiza ({len(mems)} kayit) ---")
            for m in mems:
                print(f"  [{m['category']}|onem:{m['importance']}] {m['content']}")
            print("--------------------------------------\n")
            continue

        resp = await handle_player_message(sender="Oyuncu", message=user_msg)
        m = resp["metrics"]
        print(f"{ai_name}: {resp['reply']}")
        print(
            f"   [hiz: {m['tokens_per_sec']} tok/s | ttft: {m['ttft_ms']} ms | "
            f"toplam: {m['total_ms']} ms | ani: {m['memories_used']}]\n"
        )


if __name__ == "__main__":
    asyncio.run(main())
