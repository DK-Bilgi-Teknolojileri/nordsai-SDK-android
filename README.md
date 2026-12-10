# NordsAI Android / Kotlin SDK

<!-- nordsai-shared-backend-contract:start -->
> **11 Kasım 2026 — Ortak backend contract paketi 1.0.0:** Unity, React Native, Swift ve Kotlin için backend'e verilecek güncel sözleşme [ortak devir giriş sayfasındadır](docs/shared-backend-contract.md).
> Bu belgedeki platform/ürün ayrıntıları korunur; backend wire/API sözleşmesinde birleşik paket önceliklidir. Eski “tek ana rehber” ve endpoint durum ifadeleri ilgili tarihin kaydıdır. Yerel client şemaları bütün ailelerin server validator'ı olarak kullanılmamalıdır.
<!-- nordsai-shared-backend-contract:end -->

Native Android library · `ai.nords:nordsai-android:0.1.0-alpha.0` · Android API 26+ · Kotlin / Java 17.

Unity, React Native ve native Swift ile aynı ingestion protocol 1, mobil event schema 3, usage v1 ve feature config v1 sözleşmeleri kullanılır. SDK ailesi **android_kotlin**, platform **Android**. Yerel collector ve ortak backend/panel devri dahildir. Şirketin gerçek backend bağlantısını backend geliştiricisi yapacaktır.

## Dağıtım ve kurulum

İmzalı yayın hazırlığı: [Maven Central / backend-release devir rehberi](docs/maven-central-publishing.md).
PGP signing, dokümantasyon JAR’ı, bundle verification ve manuel CI akışı hazırdır; hesap/namespace,
lisans, kalıcı yayıncı anahtarı ve gerçek Portal yayını backend/release ekibindedir.
Yerel Maven/AAR build’i signing secret gerektirmez.

Teslim ZIP'i `releases/` altındadır. ZIP içinde `maven/`, standalone AAR, kaynak JAR, demo APK, bağımsız müşteri uygulaması, sözleşmeler, rehberler ve test kanıtları bulunur. Maven Central'a yayımlanmış bir sürüm olduğu iddia edilmez. ZIP'teki Maven dizinini kuruluş Maven sunucunuza yükleyin veya yerel klasör olarak ekleyin:

```kotlin
// settings.gradle.kts — ZIP açıldıktan sonra maven/ klasörünün gerçek yolu
repositories {
    maven { url = uri("/absolute/path/to/nordsai-release/maven") }
    google()
    mavenCentral()
}
// app/build.gradle.kts
implementation("ai.nords:nordsai-android:0.1.0-alpha.0")
```

Maven metadata Kotlin stdlib ve OkHttp/Okio bağımlılıklarını taşır. Yalnız AAR dosyasını `libs/` içine koyuyorsanız `implementation(files("libs/nordsai-android-0.1.0-alpha.0.aar"))` yanında `implementation("com.squareup.okhttp3:okhttp:4.12.0")` ve Kotlin stdlib gerekir; Maven tercih edilir. SDK AndroidX runtime veya reklam/attribution SDK'sı gerektirmez. INTERNET izni AAR manifestinden birleşir; runtime izin penceresi açmaz.

Meta App Events kullanacak uygulamalar Meta SDK’yı kendi app modülüne ekleyip izin kontrollü [Kotlin entegrasyon örneğini](sample/meta-app-events/README.md) kullanabilir.

## Panelden uygulamaya

1. Panelde Native Android / Kotlin target'lı proje ve ortam açın. `app_id`, `environment`, HTTPS origin ve public ingestion SDK key alın. Server secret veya panel JWT'sini uygulamaya koymayın.
2. İlk mobil feature snapshot'ını yayımlayın. Backend'in `android_kotlin` enum ve key kapsamını desteklemesi gerekir.
3. `Application.onCreate` içinde tek client oluşturun ve lifecycle'ı bağlayın:

```kotlin
val nords = NordsClient.create(
    this,
    NordsOptions(
        appId = "panel-app-id", environment = Environment.PRODUCTION,
        appVersion = "1.0", buildNumber = "1",
        requireFeatureConfig = true,
        requirePrivacyDecision = true, requiredPrivacyNoticeVersion = "notice-v1"
    ),
    DeliveryOptions("https://your-ingestion-origin.example", "public-ingestion-key", enabled = false)
)
nords.attachLifecycle(this)
```

4. Açık kullanıcı seçimini kendi gizlilik ekranınızdan uygulayın. Restore edilen tercihler otomatik okunur; ilk kurulumda kimlik veya event üretilmez. Amaçları gerçek CMP/UI sonucuna eşleyin:

```kotlin
val input = PrivacyDecisionInput(
    noticeVersion = "notice-v1", validForMs = hostChosenValidityMs,
    purposes = mapOf(
        Purpose.ANALYTICS to analyticsChoice,
        Purpose.DIAGNOSTICS to diagnosticsChoice,
        Purpose.ADVERTISING_MEASUREMENT to advertisingChoice,
        Purpose.CROSS_APP_TRACKING to Consent.DENIED
    )
)
nords.updatePrivacy(input).thenAccept { update ->
    // update.evidenceJson: authenticated host outbox'ınıza kalıcı yazın.
    // Host evidence ACK alındıktan sonra configureDelivery(enabled = true).
}
```

`enabled=false` analytics batch teslimini kapatır; consent varsa public feature config GET çalışabilir. Evidence/outbox gönderimini bu SDK yapmaz. Önceki kaydın evidence ACK durumunu uygulama açılışında host doğrulamalı; delivery varsayılanını bu sonuca göre açmalıdır. [Privacy entegrasyonu](docs/privacy-integration.md).

5. Geliştirme ortamında config GET, test event ve kalıcı batch ACK'i doğrulayın:

```kotlin
nords.recordInteraction() // Anlamlı kullanıcı etkileşiminde; 30 saniye sonra idle.
nords.screenView("home")
nords.action("signup.submit", EventData().string("entry_point", "home"))
nords.checkpoint()
nords.flush().thenAccept { delivery -> /* snapshot ile teşhis edin */ }
```

`ACCEPTED`, event'in yerel SQLite transaction'ına yazıldığını belirtir. Sunucu teslim kanıtı ayrı batch receipt'tir. Dönen `CompletableFuture` tamamlanmadan yazımın kalıcı olduğu varsayılmaz. Ana UI thread'inde `get/join` kullanmayın; callback'lerden UI'ı `runOnUiThread` ile güncelleyin. Birden çok event API çağrısı tek worker üzerinde çağrı sırasıyla işlenir.

6. Panel Event Debug'da doğru app/environment/sdk/platform filtresiyle eventleri görün. Production HTTPS/key/config ile gerçek backend kabulünü tamamlayıp müşteri uygulamanızı yayımlayın. Son kullanıcıya SDK ayrıca kurulmaz; AAR uygulama içine paketlenir.

## Yerel geliştirme ve doğrulama

Gerekenler: JDK 17+, Android SDK platform 37, API 26+ emülatör, Python 3.11+. Build araçları sabitlenmiştir: Gradle 9.4.1 / AGP 9.2.1 / AGP built-in Kotlin 2.2.10. Bunlar en yeni sürüm oldukları için seçilmedi; doğrulanmış teslim kombinasyonudur. [AGP 9.2 resmi uyumluluk bilgisi](https://developer.android.com/build/releases/agp-9-2-0-release-notes).

```sh
export ANDROID_HOME="$HOME/Library/Android/sdk"
# local.properties içinde sdk.dir ayarlayın veya ANDROID_HOME kullanın.
python3 -m venv .venv
.venv/bin/pip install -r tools/requirements.txt
.venv/bin/python tools/collector.py --port 8765 --db output/collector.sqlite
```

Başka terminalde:

```sh
adb reverse tcp:8765 tcp:8765
./gradlew :sdk:testDebugUnitTest :sdk:connectedDebugAndroidTest :sdk:lintRelease
./gradlew :sdk:publishReleasePublicationToDistributionRepository :sample:assembleDebug
./gradlew -p customer :app:assembleDebug :app:assembleRelease :app:connectedDebugAndroidTest
.venv/bin/python tools/customer_acceptance.py
.venv/bin/python tools/validate_contracts.py
.venv/bin/python tools/test_collector.py
```

Collector sadece loopback'e bağlanır, sabit fixture key'i kullanır; production servisi değildir. Yerel Event Debug: [http://127.0.0.1:8765](http://127.0.0.1:8765). Debug demo için `adb install -r sample/build/outputs/apk/debug/sample-debug.apk` ve `adb shell am start -n ai.nords.sample/.MainActivity`. HTTP yalnız development + loopback'te geçerlidir. Debug manifest cleartext izni içerir; Release manifesti içermez. Fiziksel cihazda yerel fixture için `adb reverse` kullanılabilir.

Tam tekrar üretim akışı: [tools/verify.sh](tools/verify.sh). ZIP kurulum kontrolü `tools/verify_release.py` ile ayrı klasörde yapılır. Test kapsamı ve sınırlar: [docs/verification.md](docs/verification.md).

## Davranış ve sınırlar

- Rastgele installation UUID, SQLite kimlik/kuyruk/config: app/environment scope'u, WAL, FULL sync, checksum, process lock, yedekleme dışı app-private alan. Uygulama silinirse veya app verisi temizlenirse yeni kurulum olur. RN/Swift/Unity SQLite dosyalarından migration iddiası yoktur.
- Session yeni process'te yenilenir. Ön plan/arka plan ve Activity geçişleri otomatik izlenir. Arka plan aktif süreye eklenmez; 30 dakika arka plan veya 24 saat session yaşı rotasyon doğurur. Süreler options ile değişebilir.
- Etkileşim kaynağı host'tur: `recordInteraction` veya `setActivity(ACTIVE/IDLE/LOADING/INTERRUPTED)`. Screen adları otomatik okunmaz. [Event ve usage rehberi](docs/events.md).
- Kuyruk en fazla 2048 event / 8 MiB; dolduğunda yeni yazım reddedilir, eski veri sessizce silinmez. Max 100 event / 256 KiB batch. ACK sonrası atomik silme; event ID'leri retry boyunca korunur.
- Expired feature snapshot optional modülleri kapatır. Zorunlu consent/identity/sessions açıktır; remote policy kullanıcı izni veremez veya local false'u aşamaz. Foreground config polling, background checkpoint ve gönderme denemesi vardır. OS process'i öldürürse son checkpoint'ten sonraki dilim kaybolabilir; arka planda çalışma/son callback garantisi yoktur.
- Reklam geliri, attribution, deep link ve purchase API'leri host callback raporudur. Native crash motoru, MMP/mediation ve server purchase verification ayrı entegrasyonlardır; katalogda desteklenmiş gibi gösterilmez.
- TLS doğrulaması standart platform/OkHttp zinciridir; redirect, cookie, implicit auth ve bağımsız HTTP cache kapalıdır. Public key loglanmaz. [Backend ve ortak panel devri](docs/backend-panel-handoff.md).

Başlangıç analizi: [docs/analysis-and-plan.md](docs/analysis-and-plan.md). Kapsam karşılaştırması: [docs/parity.md](docs/parity.md).
