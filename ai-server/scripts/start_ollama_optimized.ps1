# RTX 5070 12 GB icin Flash Attention + Q8_0 KV Cache ile Ollama ortam degiskenleri
# Bu scripti yonetici olmadan PowerShell'de calistirip mevcut oturumda veya kalici ayarlayabilirsin.

[System.Environment]::SetEnvironmentVariable("OLLAMA_FLASH_ATTENTION", "1", "User")
[System.Environment]::SetEnvironmentVariable("OLLAMA_KV_CACHE_TYPE", "q8_0", "User")

Write-Host "OLLAMA_FLASH_ATTENTION=1 ve OLLAMA_KV_CACHE_TYPE=q8_0 kullanici ortam degiskeni olarak kaydedildi." -ForegroundColor Green
Write-Host "Degisikliklerin devreye girmesi icin sag alt tepsiden Ollama'yi kapatip yeniden acin." -ForegroundColor Yellow
