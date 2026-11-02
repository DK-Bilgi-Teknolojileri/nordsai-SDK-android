# Kotlin privacy v1 entegrasyonu

Legacy `setConsent` yalnız analytics kök kapısıdır. Yeni müşteride `requirePrivacyDecision=true` ve notice sürümü kullanın. SDK otomatik izin vermez; kendi UI/CMP'nizin kesin sonucunu `updatePrivacy` ile uygulayın. Demo ekranı açıklayıcı örnektir; kuruluşunuzun nihai gizlilik metni değildir.

Purpose eşlemesi ortak Swift/RN/Unity sözleşmesidir: analytics session/usage/temel eventleri; diagnostics loading/handled_error; advertising_measurement ad revenue/attribution raporunu açar. Cross_app_tracking kendi başına takip motoru kurmaz. Unknown/denied kapalıdır. Analytics kök izni olmadan başka amaç toplama başlatamaz.

Karar değişimi eski kimlik, event kuyruğu ve config cache'i temizler. Yeni grant yeni kurulum/session açar. In-flight ağ işleri iptal edilir; generation kontrolü eski cevapların yazmasını engeller. Gönderilmiş byte'ların sunucuya ulaşması geri alınamaz; backend proof revocation ile yarışı kapatmalıdır. Tercih/evidence kaydı analytics DB'den ayrı, backup dışı AtomicFile içinde kalır. Ayrı pending marker yarım kalmış yazımın eski grant'i restore etmesini engeller. Güncelleme future'ı hata verirse collection fail-closed olur; UI kaydedildi dememelidir. Disk pending marker'ı bile yazamıyorsa sonraki process'in eski disk halini görebileceği sınır host storage/CMP kontrolü gerektirir.

Karar soğuk başlangıçta orijinal UUID/zaman ile restore edilir; grant tarihi yenilenmez. Scope, notice, expiry ve backlog proof/purpose eşleşmesi doğrulanır. UTC yanında process monotonic deadline bulunur. İşletim sistemi saatinin süreçler arasındaki güvenilirliği istemci tarafından kanıtlanamaz; backend kendi saatiyle expiry kontrol eder. Validity teknik sınırı60s–366gündür; müşterinin retention veya hukuki izin süresi olarak varsayılmaz.

Managed karar bir kez uygulandıktan sonra legacy grant onu aşamaz. Legacy denied/unknown acil kapatma sağlar ve pending tombstone yazar; kalıcı yeni karar için updatePrivacy kullanılır. Kullanıcı daha sonra yeniden izin verdiğinde yeni karar üretilmelidir.

`audience`, parentalAuthorization, GPC ve sale/share alanları host beyanıdır. Doğrulanmış parental beyan olmadan çocuk grant'i reddedilir; beyan olsa da advertising/cross tracking kapalıdır. `host_verified` SDK'nın yaş/ebeveyn doğrulaması yaptığı anlamına gelmez. GPC=true sale/share opt-out'u zorlar ve cross tracking'i kapatır. Host bu beyanları gerçek CMP/ürün akışıyla sağlamalıdır.

Android OS tracking durumu not_applicable'dır; SDK GAID, Android ID, IMEI veya fingerprint toplamaz. Cross-app provider için analytics + advertising + cross tracking, adult ve opt-out/GPC olmaması gerekir. `canInitializeAdvertisingProvider(true)` bu kapıyı değerlendirir; false parametresi yalnız gerçekten first-party ölçüm yapan provider içindir. Dış provider başlatma/durdurma ve vendor consent/child flags'i host sorumluluğundadır. Callback başında `capturePrivacyContext`, callback sonunda `isPrivacyContextCurrent` kullanın; eski kararın callback'ini yeni izinle kaydetmeyin.

## Evidence ve veri hakları

`updatePrivacy` hem decisionJson hem tam evidenceJson döndürür. Evidence sürüm1, tam decision, installation_id, supersedes_decision_id ve previous_installation_id alanlarını içerir. Bunlar authenticated host durable outbox'ına yazılıp POST /v1/privacy-decisions ile gönderilir. Public SDK key subject kimliği değildir; secret SDK içine gömülmez. Evidence ACK gelene kadar `DeliveryOptions.enabled=false` tutun. Tercih ve host outbox farklı transaction'lardır; host outbox yazımı başarısızsa teslimi durdurup authoritative tercihi tekrar doğrulayın.

SDK evidence/rights endpointlerini otomatik çağırmaz. `makeDataRightsRequest("access"|"erase")` yalnız sözleşmeye uygun gövde oluşturur. Host kullanıcı/support kimliğini doğrulayıp POST /v1/privacy-requests göndermelidir. Eski anonim kurulumla bağı UUID'yi bilmekle kanıtlanamaz. Server-issued scope credential veya doğrulanmış host oturumu gerekir. Yerel izin temizliği sunucudaki eski veriyi silmez.

Backend proof bilinmiyorsa425 + Retry-After, revoked/amaç dışıysa receipt içinde terminal invalid_event vermelidir. Decision head/CAS, replay suppression, scoped immutable payload ve idempotency gerekir. Silme raw/projection/cache/export/downstream ve backup restore tombstone kapsamına yayılır. Yerel fixture yalnız kendi SQLite dosyasını işler; production silme tamamlandı kanıtı değildir.

## Android veri envanteri

Random installation UUID pseudonymous Device ID'dir; anonim veri iddiası yapılmaz. Toplanan alanlar app/env/sdk/platform sürümü, event/session UUID, UTC zaman ve cumulative kullanım; host seçimine göre screen/action/onboarding, bounded attributes, diagnostics ve isteğe bağlı purchase/ad/attribution raporudur. Otomatik konum, contacts, kamera, mikrofon, bildirim veya reklam ID izni istenmez. Public key uygulama içine girebilir; server secret giremez. Tercih DB'den ayrı tutulur ve opt-out sırasında korunur.

Google Play Data safety, saklama/silme, politika metni, controller/processor rolleri, alıcılar ve transfer bilgileri gerçek etkin modüller ve kuruluş sözleşmeleriyle tamamlanır. Bu teknik teslim genel mevzuat uygunluk sertifikası değildir. Ortak makine sözleşmeleri privacy/ altındadır; Kotlin sdk_name rights enum'una eklenmiştir.
