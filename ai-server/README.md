# AI Server (Aşama 1 — Paket 1)

Minecraft'tan bağımsız çalışan yerel AI sunucusu (Python 3.12 + FastAPI + Ollama + SQLite FTS5).

## Windows 11 PowerShell Kurulumu

Proje kök klasöründe (`minecraft-ai-friend`):

```powershell
cd ai-server
python -m venv .venv
.\.venv\Scripts\Activate.ps1
pip install -r requirements.txt
```

### 1. Ollama VRAM Optimizasyonu (RTX 5070 12 GB)
Flash Attention ve `q8_0` KV Cache açmak için bir kez çalıştır ve ardından sistem tepsisinden Ollama'yı yeniden başlat:
```powershell
.\scripts\start_ollama_optimized.ps1
```

### 2. Birim Testlerini Çalıştır
```powershell
pytest
```

### 3. Canlı Terminal Sohbetini Dene (Kişilik + Kalıcı Hafıza Testi)
```powershell
python scripts/cli_chat.py
```

### 4. Gerçek RTX 5070 Performans Testi
Minecraft 1.20.1 + YouTube açıkken çalıştır:
```powershell
python scripts/benchmark_vram.py
```

### 5. WebSocket Sunucusunu Başlat (Forge Modu İçin)
```powershell
uvicorn app.main:app --host 127.0.0.1 --port 8765
```
