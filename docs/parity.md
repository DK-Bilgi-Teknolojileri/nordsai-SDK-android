# Teslim kapsamı eşlemesi

| Alan | Referans | Kotlin teslimi |
| --- | --- | --- |
| Mobil18event / typed attributes | RN/Swift schema3 | Aynı alanlar, android_kotlin/Android |
| Session / cumulative mobil usage | usage v1 | elapsedRealtime,4durum,UTC günleri,background hariç |
| Kalıcı installation/queue/ACK | Native SQLite | WAL/FULL/checksum/process lock |
| Consent/revoke | Tüm SDK'lar | Kimlik+kuyruk+config temizliği,stale callback engeli |
| Privacy v1 | Son RN/Swift/Unity | Amaçlar,kalıcı karar,pending marker,proof,evidence/rights gövdesi,provider context |
| OS tracking | Swift ATT/RN bridge | Android not_applicable; reklam ID toplanmaz |
| Güvenilir teslim | Tam receipt,backoff,dedup | Aynı sınıflandırma; sunucu scoped event ID dedup |
| Feature policy/cache/polling | Ortak mobil v1 | Aynı revision/expiry/dependencies; local false üstündür |
| Native lifecycle | Platform adaptörleri | Application callbacks,700ms stop debounce |
| Bağımsız paket tüketimi | npm tarball/Swift ZIP | Maven repo+AAR+sources; ayrı Android customer projesi |
| Native kabul | iOS/RN platform kanıtları | API37 emülatör,SQLite/HTTP/SIGKILL/offline/cache/revoke |
| Şirket backend/panel | Ayrı entegrasyon | Kotlin'i kapsayan sözleşme ve birleştirilmiş devir |
| Provider motorları | Ayrı işler | Katalogda provider_required/backend_required |

Test sayısı eşitliği kalite ölçütü değildir; farklı dillerin adaptör/dal sayısı farklıdır. Ölçülen Android sonuçları verification.md'de bulunur. Fiziksel Android/OEM, API26 cihazı, gerçek şirket backend'i ve mağaza yayını bu yerel emulator tesliminde tamamlandı diye raporlanmaz. Swift'in fiziksel iPhone/imzalı archive kanıtı Android fiziksel kabulüne dönüştürülmez.
