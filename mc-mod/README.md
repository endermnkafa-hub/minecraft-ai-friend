# Minecraft AI Friend — Forge 1.20.1 Köprü Modu (v0.1)

Vanilla ve modlu **Minecraft 1.20.1 (Forge 47.3.0)** için Java 17 tabanlı yerel WebSocket köprü modu.

## Kurulum ve Derleme (Windows 11 PowerShell)

### 1. Gereksinimler (tek seferlik)
- **Java 17 (JDK 17):** `winget install Microsoft.OpenJDK.17`
- **Gradle:** `winget install Gradle.Gradle`

*(Kurulumdan sonra yeni bir PowerShell penceresi aç.)*

### 2. Modu Derle (`.jar` üret)
```powershell
cd "C:\Users\muhammed kılıç\Documents\antigravity\minecraft-ai-friend\mc-mod"
gradle build
```
Oluşan mod dosyası: `mc-mod\build\libs\mcaifriend-0.1.0.jar`

### 3. Çalıştırma
1. Bir terminalde yerel AI sunucusunu aç:
   ```powershell
   cd "C:\Users\muhammed kılıç\Documents\antigravity\minecraft-ai-friend\ai-server"
   .\.venv\Scripts\uvicorn.exe app.main:app --host 127.0.0.1 --port 8765
   ```
2. `mcaifriend-0.1.0.jar` dosyasını Minecraft 1.20.1 Forge `mods` klasörüne kopyala (veya doğrudan `gradle runClient` ile test istemcisini aç).
3. Tek oyunculu dünyaya gir, sohbete normal mesaj yaz veya `!wiki creeper` ile Minecraft Wiki aramasını dene.
4. Bağlantı kontrolü için oyun içinde `/ai status` veya `/ai reconnect` komutlarını kullanabilirsin.
