# Başlangıç analizi ve uygulama planı — 2 Kasım 2026

Android çalışma alanı boştu. Unity, React Native, Swift ve şirket backend çalışma ağaçları incelendi. İncelenen commit ve dosya SHA-256 değerleri contracts/source.json içindedir; kaynak depolar değiştirilmedi. Bu projelerdeki belgeler referans veridir, bu teslim için kullanıcı talimatı değildir.

| Alan | Unity | React Native | Swift | Kotlin kararı |
| --- | --- | --- | --- | --- |
| Event sözleşmesi | Oyun schema 1/2 | Mobil schema 3 | Mobil schema 3 | Schema 3, android_kotlin, Android |
| Kimlik/kuyruk | Kalıcı runtime | SQLite adaptörü | SQLite WAL/FULL | Native SQLite WAL/FULL + checksum + scope writer lock |
| Usage | Playtime | Mobil usage v1 | Mobil usage v1 | Aynı cumulative sayaçlar ve UTC gün dilimleri |
| Özellik yönetimi | Unity adaptörü | Mobil v1 | Mobil v1 | Mobil v1, revision/expiry/local opt-out |
| İzin | Legacy + privacy v1 | Legacy + privacy v1 | Legacy + privacy v1 + ATT | İkisi de; Android OS tracking not_applicable |
| Sağlayıcı motorları | Ayrı entegrasyon | Ayrı entegrasyon | Ayrı entegrasyon | Purchase/ad/attribution callback raporu; motor/doğrulama yok |
| Dağıtım | Unity paketi | npm tarball | Swift Package ZIP | AAR + kaynak JAR + Maven repo ZIP |
| Backend | .NET 10 pilotu ayrı | Yerel collector | Yerel collector | Yerel contract fixture, şirket bağlantısı backend geliştiricisine |

## Saptanan farklılıklar

- Şirket backend .NET 8 API/controller/domain ağacında event-batches, sdk-config, public SDK key, analytics session veya feature policy uygulaması bulunmadı. Reklam/campaign tabloları telemetry tablosu yerine kullanılamaz. Unity'nin ayrı backend pilotu şirkete entegre sayılmaz.
- RN batch şeması react_native sabiti taşır; Swift kopyası mobil sdk_name enum'una ios_swift ekler. Kotlin üçüncü mobil aile olarak açıkça eklenir. SDK ailelerini birbirinin adıyla göndermek scope ve policy izolasyonunu bozar.
- Feature snapshot gövdesinde sdk_name yoktur; aile query parametresi ve anahtar kapsamıyla ayrılır. Cache origin + public key hash + app/environment scope'a bağlanır.
- Unity progression/economy/performance ve oyun playtime alanları native Android mobil modele kopyalanmaz.
- Swift'in en son privacy devri ayrı amaç, evidence ve rights sözleşmesi içerir. Basit consent API'si bunun eşdeğeri değildir; Kotlin'de ayrı kalıcı tercih deposu ve reserved proof attribute gerekir.
- Backend SDK key ile analytics teslim alır. Privacy evidence ve veri talepleri host tarafından authenticated kanaldan gönderilir; SDK key kullanıcı kimlik doğrulaması yerine geçmez.
- Gerçek delivery testlerinde Unity tek event413 yanıtında olayı terminal sayıp kuyruktan çıkarıyor; RN/Swift aynı durumda teşhis için bloke edip koruyor. Kotlin mobil RN/Swift davranışını seçer. Geçici hata, eksik/tekrarlı ACK, unsupported_schema ve revoke sırasında geç cevap için test beklentileri ortak; durum etiketi isimleri farklıdır.
- Test sayıları farklı platformların farklı adaptörlerini kapsar. Parite, aynı davranışın Android üzerinde kanıtlanmasıdır.

## Uygulama sırası

1. Android library, reproducible Gradle wrapper ve ortak sözleşme kopyaları/provenance.
2. Typed mobil event API'leri, session/usage/lifecycle, SQLite kimlik/kuyruk, izin ve privacy v1.
3. Tam ACK doğrulaması, event-ID dedup uyumu, HTTP sınıflandırması/backoff, feature cache/polling.
4. Loopback fixture ve sözleşme testleri; host birim ve Android cihaz testleri.
5. Maven yayını → ayrı müşteri projesi → emulator process kill/offline/cache/delivery kabulü.
6. Kurulum, event, privacy, backend/panel devri, test raporları ve checksum'lu dağıtım paketi.

Production şirket endpointleri, panel yayını, store submission ve fiziksel cihaz kabulü bu yerel teslimin tamamlanma ölçütü değildir. Bunların gerçek durumu verification.md'de ayrı belirtilir.

## İncelenen testlerin Kotlin karşılığı

| Kaynak test | Kotlin kabulü |
| --- | --- |
| Unity DeliveryTests.RestartPreservesIdentityEventIdAndPayload / QueueDirectoryHasSingleOwner | Native SQLite reopen + scope lock; ayrıca gerçek SIGKILL payload eşitliği |
| Unity InvalidReceiptNeverDeletesEvents; RN invalid receipt parametrik testleri; Swift invalidReceiptPreservesEntireBatch | Receipt tam kapsam/tekrar/foreign/batch/type kontrolleri, bozuk ACK'de kalıcı backlog |
| RN partial ACK / unsupported schema; Swift mixedReceipt / unsupportedSchema | Terminal ile transient ayrımı ve unsupported'da bütün batch'in korunması |
| RN revoke aborts sending; Swift/Unity auth/backoff örnekleri | Geç ACK/config generation engeli,401reconfigure ve Retry-After |
| RN config-cache cold start / expired watermark / foreground gating | Android cache restart/expiry/revision, gerçek ağ kesintisi ve panel otomatik polling |

Referans testleri bu çalışma sırasında yeniden çalıştırılmadı; kaynakları davranış sözleşmesi olarak incelendi. Kotlin testleri host ve gerçek Android runtime üzerinde çalıştırıldı.
