# Ortak Unity / React Native / Swift / Kotlin backend ve panel devri

<!-- nordsai-shared-backend-contract:start -->
> **11 Kasım 2026 — Ortak backend contract paketi 1.0.0:** Unity, React Native, Swift ve Kotlin için backend'e verilecek güncel sözleşme [ortak devir giriş sayfasındadır](shared-backend-contract.md).
> Bu belgedeki platform/ürün ayrıntıları korunur; backend wire/API sözleşmesinde birleşik paket önceliklidir. Eski “tek ana rehber” ve endpoint durum ifadeleri ilgili tarihin kaydıdır. Yerel client şemaları bütün ailelerin server validator'ı olarak kullanılmamalıdır.
<!-- nordsai-shared-backend-contract:end -->

2 Kasım 2026 · Kotlin0.1.0-alpha.0 · sdk_name=android_kotlin · platform=Android.

Bu rehber ortak planın Kotlin'i kapsayan birleştirilmiş güncellemesidir. Referans depolarda değişiklik veya production deployment yapılmadı. Şirketin .NET8 backend'inde SDK ingest/config endpointleri bulunmadı. Unity'nin ayrı .NET10 pilotu, Swift/RN collector'ları şirket API'sinin yerine geçmez. Backend geliştiricisi aşağıdaki sözleşmeleri kendi auth/storage/panel katmanına bağlayacaktır.

## Makine sözleşmesi değişiklikleri

contracts/source.json incelenen her deponun commit, dirty durumu ve contracts/docs dosya hash'lerini tutar. Swift kopyası mobil modelin güncel ortak tabanıdır; RN ve Unity kaynaklarıyla ayrıca karşılaştırıldı.

- `batch.schema.json`: Unity1/2 kolu ve bütün mobile properties/usage tanımları korunur. Mobil schema3 sdk_name enum'una `android_kotlin` eklenir: react_native | ios_swift | android_kotlin.
- `capabilities.json`: event_schemas.android_kotlin=[3]. Her ortak feature için Kotlin platform girişi ve minimum sürüm eklenir. Sağlayıcı gerektiren ad_mediation/attribution_service/native_crashes, backend gerektiren purchase_verification implemented olarak işaretlenmez.
- `openapi.json`: sdk-config query sdk_name enum'una android_kotlin eklenir. Referanslar yerel genişletilmiş batch ve mevcut feature/receipt şemalarına gider.
- `features.schema.json`, `receipt.schema.json`, Unity config/feature şemaları değiştirilmez. Kotlin mobil config v1 kullanır; Unity'nin oyun config gövdesini kabul etmez.
- `privacy/rights-request.schema.json`: android_kotlin SDK ailesi eklenir. Decision/evidence body aynı privacy v1 anlamını korur.
- `contracts/examples/batch-kotlin.json`: emülatörde gerçek Kotlin encoder'dan çıkarılmış18 farklı mobil event içeren batch'tir.

Kopyalanacak değişiklikleri backend'in tek ortak contract paketinde uygulayın; eski RN `sdk_name=react_native` const validator'ını aynen alıp Kotlin eventlerini reddetmeyin. Schema numarasını değiştirmeye gerek yoktur; ek SDK ailesi aynı mobile modeldir.

## Müşteri kurulum akışı ve panel

1. Tenant yetkilendirmesiyle proje/app oluşturulur; değişmez app_id atanır. Görünen uygulama adı credential değildir.
2. Development/staging/production ortamları ve SDK target'ları açılır. Panelde Native Android / Kotlin seçeneği eklenir. Bir mobil uygulama projesi aynı dashboard altında RN, Swift, Unity ve Kotlin target barındırabilir; policy head ve key scope ailesine göre ayrıdır.
3. Public ingestion key tenant/app/environment/sdk_name kapsamına bağlanır; plaintext sadece oluşturma/rotation anında gösterilir, hash/fingerprint saklanır. Panel JWT veya server secret SDK'ya verilmez. Key revoke/rotation desteklenir.
4. İlk uyumlu immutable feature snapshot'ı hazırlanır; panel appId, environment, baseUrl, publicKey ve Maven dependency snippet'ini birlikte verir. Kotlin örneği README'deki API ile aynı olmalıdır.
5. Müşteri AAR/Maven'i kurar, Application içinde lifecycle bağlar, kendi UI/CMP kararını kalıcı uygular, host evidence ACK sonrası batch delivery'yi açar.
6. Bağlantı kontrolü gerçek config GET + screen/action + durable batch ACK ile yapılır. Panelde sadece HTTP isteği geldi diye 'entegrasyon tamam' yazmayın. Geliştirme Event Debug, son config revision, son accepted event ve app/env/sdk/platform bilgisi gösterilmelidir.
7. Production HTTPS/key/policy ve release build kabulünden sonra müşteri uygulamasını mağazaya gönderir. Son kullanıcı SDK kurmaz.

Panel feature ekranı capabilities kataloğunu render eder. Zorunlu modüller kapatılamaz; mevcut SDK'nın sağlayamadığı provider motorları etkin toggle olarak sunulmaz. 'Purchase raporu' ile 'server purchase verification', 'attribution raporu' ile 'MMP install attribution' ayrı yeteneklerdir. Local opt-out ve kullanıcı izninin remote policy üstünde olduğu açıkça yazılmalıdır.

## GET /v1/sdk-config

Header: `X-Nords-Public-Key`. Query: `app_id`, `environment`, `sdk_name=android_kotlin`, `catalog_version=1`. Başarılı200 gövdesi tam mobil FeatureConfig snapshot'ıdır; en fazla64KiB.

Key'i body/query'den bağımsız yetkili tenant/app/env/sdk kaydıyla doğrulayın. Policy head anahtarı bu scope'u içermelidir. config_version=1, catalog_version=1, revision pozitif safe integer, UTC Z expiry. Revision immutable'dır; expiry uzatma dahil her değişiklik yeni revision gerektirir. Aynı revision aynı normalize edilmiş payload'la gelebilir; geriye revision veya aynı revision/farklı içerik reddedilir. Concurrent panel edit CAS/audit kullanmalıdır.

`consent`, `identity_queue`, `sessions` true kalır. Provider/backend motorları false kalır. Bilinmeyen modül/setting reddedilir. checkpoint_interval_ms1000–300000. Snapshot süresi bitince optional collection kapanır; expired olmadan yeni revision yayımlayın. SDK cache'i origin+key fingerprint+app/env'e bağlar; key rotation yeni binding'dir.

401/403 auth/scope/revoke; 408/425/429/5xx geçici; Retry-After saniye veya HTTP-date. Redirect yoktur. Client config GET foreground'da varsayılan15dakika, backoff ile yeniler; elle refresh normal polling aralığını aşabilir, aktif backoff'u aşamaz. Aynı andaki refresh'ler aynı commit edilmiş sonucu paylaşır. Background'da sürekli polling garantisi yoktur.

## POST /v1/event-batches

Aynı public header, JSON. Protocol1,100event ve256KiB. `game_id` proje app_id'sine map edilir. Kotlin schema3, android_kotlin, Android ve analytics_consent=granted gönderir.

Sunucu sırası: key/scope yetkilendir → byte/event limitleri → JSON schema ve event-specific semantic kontroller → managed privacy proof/scope/installation/purpose/expiry/revocation → atomik insert veya scoped payload-fingerprint dedup → durable transaction commit → tam receipt.

Receipt yalnız batch_id, accepted_event_ids ve rejected_events içerir. Her gönderilen ID tam bir defa accepted veya rejected içinde bulunur; başka ID, eksik ID, çakışan/tekrar ID kabul edilmez. HTTP200/204 tek başına teslim kanıtı değildir. ACK en fazla64KiB.

| Reject code | retryable | Kotlin davranışı |
| --- | --- | --- |
| transient_store_failure | true | ilgili event kalır, backoff |
| unsupported_schema | false önerilir | tüm batch kalır, reconfigure/müdahale bekler |
| invalid_event, invalid_usage, invalid_playtime | false | terminal; silinir, rejectedEvents artar |
| expired_event, event_id_conflict | false | terminal; silinir, sayılır |

Aynı scoped event ID + aynı canonical payload'ı yeniden accepted sayın. Retry yeni batch UUID kullanabilir; dedup'ı batch ID'ye bağlamayın. Aynı ID/farklı payload event_id_conflict'tir. Key kapsamı tenant/app/environment/sdk_name olmalı, ID tek başına global authorization olmamalıdır.

Kotlin401/403 ve diğer kalıcı HTTP hatalarında bloke olur; configureDelivery ile düzeltilmiş credential verilene kadar veri kalır. 413batch'i yarıya indirir; tek event413 ise bloke olur. 408/425/429/5xx, bozuk/eksik receipt, network/response-limit hataları exponential jitter backoff yapar. Retry-After üst sınırı24saat; normal backoff tabanı1s, tavan60s. Bunlar bellek durumudur; process restart'ta credential/policy hatası yeniden denenebilir, event ID'leri değişmez. Gönderim at-least-once, sunucu dedup ile idempotent'tir; uçtan uca exactly-once iddiası yoktur.

## Veri modeli ve dashboard projection

Şirketin reklam/campaign tablolarından ayrı analytics ingestion ve projection katmanı gerekir. Projects/Environments/SDKTargets/PublicSDKKeys, immutable FeaturePolicies+heads+audit, scoped RawTelemetryEvents+hash, Sessions/DailyUsage ve authenticated privacy evidence/rights işlerini modelleyin. Tenant her authorization/projection anahtarında bulunmalıdır. Public key ve request body loglarını erişim loglarına dökmeyin.

Usage checkpoint'lerini toplamayın. Session scope'unda en yüksek geçerli checkpoint_index'i atomik uygulayın. Foreground=active+idle+loading+interrupted; elapsed>=foreground. Günlük toplamlar session toplamlarına eşittir, duplicate gün yoktur ve günler anchor/elapsed aralığındadır. Ayrıca session içinde index/cumulative monotonicity doğrulanmalıdır. Gecikmeli eski checkpoint yeni durumu geri alamaz. Sequence boşluğu, out-of-order geliş ve eksik session_end normaldir.

Kotlin/RN/Swift ortak dashboard screen/action/onboarding/session/daily active görünümünü paylaşır. SDK/platform filtreleri korunur; Unity oyun progression/playtime görünümü ayrı semantik kullanır. app_open mağaza install/first_open değildir. Purchase verified=false host raporudur; transactionID üzerinden store server doğrulaması ayrı yapılır. Sağlayıcı callback raporunu MMP/verilmiş reklam geliri doğrulaması diye sunmayın.

## Privacy ve production kabulü

[Privacy entegrasyon rehberi](privacy-integration.md) evidence/rights gövdeleri, amaçlar ve host outbox sınırını açıklar. Ortak privacy karar head/CAS ve revocation tombstone'larını uygulayın. Bilinmeyen proof425, revoked proof terminal invalid_event. Public SDK key evidence/rights için subject authentication yerine geçmez.

Event/evidence/log retention, backup TTL, rights SLA, silme ve restore suppression açık production config'i olmalıdır. Yerel purge sunucudaki veriyi silmez. Production silme raw/derived/export/cache/downstream ve backup restore kapsamını içerir.

Yerel fixture mobil sözleşme, scoped event dedup/durable ACK, basit config revision/panel, authenticated fixture-subject evidence/access/erase kabulünü çalıştırır. Tenant sistemi, gerçek auth/key yönetimi, dağıtık transaction/projection, notice registry, worker cleanup, DPA veya production retention uygulanmış değildir. Sabit fixture subject/key production'da kullanılmaz. Şirket endpointleri hazır olduğunda aynı wire fixture ve negatif testleri gerçek .NET8 servisine uyarlayın; HTTPS, gerçek key rotation, offline/restart/revoke ve tenant izolasyonunu tekrar kabul edin.

## İmzalı SDK yayını — 4 Kasım 2026

[Maven yayın ve backend/release devri](maven-central-publishing.md), PGP signing, Central bundle,
CI variables/secrets ve hesap/namespace/lisans adımlarını açıklar. Kullanıcı bu kimlik bilgilerini
backend/release ekibine bıraktı. Teknik akış geçici anahtarla doğrulandı; production anahtarı,
Central hesabı/Publisher planı, DNS doğrulaması ve public yayın henüz tamamlanmadı. Bu işler
ingestion/backend geliştirmesinden bağımsız release kapsamıdır. Kendi HTTPS Maven repository’miz
mevcut dağıtım seçeneğidir; SDK boyutu Maven Central kullanma zorunluluğu oluşturmaz.
