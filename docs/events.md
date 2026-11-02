# Mobil event ve kullanım sözleşmesi

Protocol 1 / schema 3 / usage_definition_version 1. Panel app_id değeri ağ üzerinde geriye uyumluluk için game_id alanındadır. Her event android_kotlin, Android, SDK sürümü, ortam, kurulum/session UUID'leri, session içi sequence ve UTC zaman içerir. UUID reklam kimliği veya fingerprint değildir.

| API / kaynak | Wire event | Feature | Default |
| --- | --- | --- | --- |
| grant / startSession | session_start | sessions | zorunlu |
| checkpoint / lifecycle | session_activity | sessions | zorunlu |
| endSession / rotation | session_end | sessions | zorunlu |
| her process grant / restore | app_open | app_lifecycle | açık |
| screenView | screen_view | screens | açık |
| action | action | actions | açık |
| startOnboarding | onboarding_start | onboarding | açık |
| completeOnboardingStep | onboarding_step_complete | onboarding | açık |
| completeOnboarding | onboarding_complete | onboarding | açık |
| abandonOnboarding | onboarding_abandon | onboarding | açık |
| track | custom_event | custom_events | açık |
| trackLoading | loading_summary | loading | açık |
| handledError | handled_error | handled_errors | açık |
| reportPurchase | purchase_reported | purchases | kapalı |
| reportAdRevenue | ad_revenue_reported | ad_revenue | kapalı |
| reportAttribution | attribution_reported | attribution | kapalı |
| deepLinkOpened | deep_link_opened | deep_links | kapalı |
| experimentExposure | experiment_exposure | experiments | kapalı |

EventData immutable builder'dır. String, boolean, Int64, finite double ve .NET Decimal aralığında decimal değerleri type + invariant string olarak yazar. En çok32 attribute ve değer başına256 UTF-16 code unit. Managed privacy modunda reserved nords_privacy_id için bir yer ayrılır; host en çok31 attribute kullanır. Custom event ayrıca custom_name ekler, dolayısıyla managed custom event'te host en çok30 başka attribute sağlar. Hassas anahtarlar ve reserved proof reddedilir; bu kontrol serbest metnin güvenli olduğuna dair içerik filtresi değildir. Uygulama PII göndermemelidir.

Developer identifier alanları 1–128 ASCII `[A-Za-z0-9][A-Za-z0-9_.:-]*`, custom event/attribute key 1–64 harfle başlayan `[A-Za-z][A-Za-z0-9_.-]*` değerleridir. Ham URL, exception message/stack, receipt, kişisel screen adı gönderilmez. Purchase verified=false kalır; revenue negatif olamaz, currency üç büyük harftir. Deep link host router'ın güvenli route adıdır.

Onboarding tek aktif flow tutar; adım1'den başlayıp bir artar. Başarılı SQLite commit'i olmadan flow/step ilerlemez. Session rotation ve remote onboarding=false aktif flow'u sıfırlar. Exposure session başına experiment/variant/revision üçlüsüyle tekilleşir; en çok1024 üçlü tutulur.

## Usage

Android SystemClock.elapsedRealtime cihaz uykusunu içeren monotonik süre kaynağıdır. Mutlak monotonic değer ağ üzerinde gönderilmez. Session açılış UTC zamanı bir defa çıpalanır; telefon saatindeki ileri/geri atlamalar süre veya gün dağılımına eklenmez. `occurred_at_utc` gerçek sistem duvar saatidir ve onunla farklılık gösterebilir.

Foreground dört ayrı duruma bölünür: active, idle, loading, interrupted. Toplamları foreground_ms'e eşittir. Background hiçbirine eklenmez. Elapsed hem foreground hem background'ı kapsar. Her UTC gün için cumulative dağılım vardır; günlük alan toplamları session alan toplamlarına eşittir. Gece yarısı aralığı iki güne bölünür.

Başlangıç durumu idle'dır. recordInteraction 30 saniyelik aktif pencere açar; gecikmiş scheduler bile bu sınırda idle'a geçişi hesaplar. setActivity manuel durumdur; host yeni durumu bildirene kadar sürer. Oyun gameplay/playtime alanları gönderilmez.

Checkpoint'ler cumulative'dir; backend SUM yapmamalı. Session scope: tenant/app/environment/sdk_name/installation/session. En yüksek geçerli checkpoint_index'i atomik uygulayın, geriye giden sayaçları reddedin. Her günlük değer de aynı checkpoint'in cumulative değeridir. session_start, app_open veya grant'i mağaza first_open/install saymayın.

Background geçişi 700ms Activity-stop debounce sonrası checkpoint alır ve gönderme dener. Activity recreate/ekran geçişi yeni session başlatmaz. Timeout arka plandan dönüşte session'ı yeniler. SIGKILL/OS kill'de session_end garantisi yoktur; son commit korunur. Queue-full durumunda sequence/checkpoint boşlukları ve eksik son event mümkündür. Kaynak process session state'i restore edilmez; yeni session aynı installation ile açılır.
