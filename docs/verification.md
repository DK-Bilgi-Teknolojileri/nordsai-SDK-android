# Android doğrulama raporu — 2 Kasım 2026

**4 Kasım 2026 yayın hazırlığı eki:** [İmzalı Maven yayın rehberi](maven-central-publishing.md)
ve [publication regression raporu](../verification/central-publishing.json). Geçici anahtarla gerçek
Gradle signing/bundle ve 14 negatif/pozitif regression testi geçti; 14 SDK unit testi ve yerel Maven
consumer build’i ayrıca doğrulandı. Central/hesap/keyserver ve Linux CI çalıştırılmadı; public yayın yok.
Aşağıdaki cihaz kabulü 2 Kasım tarihli özgün runtime kanıtıdır.

NordsAI Kotlin0.1.0-alpha.0. Son ölçümün makine raporu verification/summary.json; JUnit XML, fixture JSON ve emulator ekran görüntüleri verification/ altındadır. Dağıtım SHA-256 değerleri releases/ altında üretilir.

| Kontrol | Sonuç | Kanıt |
| --- | --- | --- |
| Host JVM birim testleri | 14/14 | verification/unit-tests.xml |
| Native Android SDK cihaz testleri | 24/24 | verification/android-tests.xml |
| Ayrı Maven consumer gerçek HTTP testi | 1/1; çoklu HTTP/config/dedup senaryosu | verification/customer-http-tests.xml |
| Python local backend sözleşme testleri | 13/13 | verification/collector-tests.json |
| Black-box müşteri kabulü | 24/24 | verification/customer-acceptance.json |
| JSON Schema ve gerçek Kotlin wire | 8 şema,19event/18farklı mobil ad; privacy evidence/rights dahil | verification/contracts.json |
| SDK Release Android Lint | 0 hata,3 sürüm önerisi | verification/lint-release.txt |
| AAR/Maven yayını | Release AAR + sources JAR + POM + Gradle metadata | build/maven/ai/nords/nordsai-android/0.1.0-alpha.0/ |
| Müşteri Debug / R8 Release | Başarılı derleme | customer/app/build/outputs/apk/ |
| R8 Release emulator smoke | Yerel debug key ile imzalı; launch ve SDK snapshot UI doğrulandı | verification/customer-release-smoke.json |
| ZIP içinden temiz Maven kurulumu | Kaynak SDK modülüne bağlanmadan Debug APK derlendi | verification/zip-consumer.json |
| Dağıtım ZIP bütünlüğü | Her dosya SHA-256, ZIP CRC ve içerik kontrolü | releases/package-verification.json |

## Ortam ve tekrar üretim

macOS arm64, Zulu OpenJDK17.0.21, Gradle9.4.1, AGP9.2.1 built-in Kotlin2.2.10, Android SDK37/build-tools37.0.0. Medium_Phone_API_37.0 arm64 AVD, Android17/API37. Yerel Python fixture loopback8765, SQLite WAL/FULL; emülatör erişimi adb reverse ile sağlandı. Gradle wrapper resmi dağıtım SHA-256 değeriyle sabitlendi. Build sürümlerinin en yeni olması şart koşulmadı; Lint'in3 uyarısı sabitlenmiş Gradle, OkHttp ve test JSON kütüphanesinin yeni sürümleriyle ilgilidir.

`tools/verify.sh` test/build/wire/consumer/rapor/paket sırasını çalıştırır. Önce ayrı terminalde `.venv/bin/python tools/collector.py --port 8765 --db output/collector.sqlite` çalıştırın; Python bağımlılığı tools/requirements.txt'dedir. Emulator testlerini aynı cihazda eşzamanlı çalıştırmayın. Black-box araç yalnız fixture'ın __control yolunu sıfırlar; gerçek backend adresi kullanmaz. Araç müşteri demo uygulamasının verisini pm clear ile sıfırlar.

## Kanıtlanan davranış

Host testleri typed Int64/Decimal hassasiyetini, immutable/bounded attributes, hassas/reserved key reddini, UTC gece yarısını, duvar/monotonic saat sapmasını, foreground aritmetiğini, feature scope/expiry/revision/type/unknown/provider/local opt-out kurallarını, receipt tamlığı/kodlarını, Retry-After ve privacy child/GPC/notice/expiry kontrollerini kapsar.

Native testler gerçek Android SQLite üzerinde restart kimlik/kuyruk koruması, yeni session, process writer lock, queue-full reddi, FULL primary writer ayarı, durable purge intent recovery ve bozuk checksum'da fail-closed davranışı ölçer. ACK atomik silme, invalid receipt/backoff,401bloklama/key reconfigure,413küçültme,terminal/transient/unsupported ayrımı ve geç ACK/config cevabının yeni kurulum/cache'i değiştirememesi doğrulanır. Concurrent refresh aynı sonucu paylaşır; cache offline açılır ve expiry'de optional event kapanır. Session timeout, geciken idle deadline ve session rotasyonunda bu sınırın korunması, onboarding/exposure ve managed privacy restore/revoke/monotonic expiry ve kalıcı acil revoke sonrasında legacy grant engeli de cihazda çalışır.

Bağımsız customer projesinde `implementation("ai.nords:nordsai-android:0.1.0-alpha.0")` kullanılır; includeBuild/project(:sdk) veya kaynak dosya kopyası yoktur. Gerçek OkHttp → Python HTTP → SQLite commit → tam ACK yolu, kayıp ACK sonrası aynı event ID dedup'ı,auth/rate limit ve panel feature değişimi denenir.

Black-box24kontrol SDK internallerine erişmez. APK kurulur, gerçek SIGKILL uygulanır; her eski event ID ve payload'ın diskten aynı geldiği, installation'ın aynı/session'ın yeni olduğu doğrulanır. adb reverse kaldırılarak ağ gerçekten kesilir; offline cold cache, otomatik foreground polling, panel toggle, batch teslimi,503backlog ve revoke/regrant kontrol edilir. Home tuşu ile Activity stop tetiklenir; debug-only receiver UI açmadan state okur ve background'ın foreground süresini artırmadığını doğrular. Privacy decision/evidence/rights gerçek Kotlin encoder'dan alınır; authenticated fixture akışı ve SIGKILL restore/tombstone denenir.

Python13test common mobile family scope'larını, feature policy izolasyonunu, kalıcı commit sonrası ACK'i, yeni batch UUID ile dedup'ı, ID conflict'i, kayıp response'u, invalid usage'ı ve en yüksek checkpoint projection'ını doğrular. Managed proof bilinmiyorsa425, evidence auth/idempotency/conflict, diagnostics purpose kapısı, withdrawal, authenticated access/erase ve replay suppression ayrıca çalışır. Bu fixture basitleştirilmiş bir test double'dır; production auth/deletion sistemi değildir.

## Sonucun sınırları

- Şirketin gerçek backend/panel bağlantısı, key yönetimi ve deployment yapılmadı; kullanıcı isteğine göre backend geliştiricisine sözleşme ve devir rehberi hazırlandı.
- Fiziksel Android/OEM cihaz, API26 runtime, cihazlar arası performans/batarya ölçümü ve Google Play submission bu teslimde çalıştırılmadı. Library minSdk26'dır; runtime kabulü API37 emülatördedir.
- R8 Release smoke imzası yerel Android debug key'idir; production signing/mağaza dağıtımı değildir. Release APK debug ProbeActivity/ProbeReceiver ve cleartext override içermez. Standalone AAR imza anahtarı içermez.
- Process kill'de son onStop/session_end garantisi yoktur; son SQLite commit korunur. At-least-once teslim sunucu event-ID dedup gerektirir. Kapasite dolduğunda eski eventler silinmez, yeni eventler reddedilir.
- Provider motorları ve authenticated host evidence outbox farklı entegrasyonlardır. Local privacy purge sunucudaki tüm veri kopyalarını sildiğini iddia etmez.
