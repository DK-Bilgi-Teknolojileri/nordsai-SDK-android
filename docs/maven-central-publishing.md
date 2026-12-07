# NordsAI Kotlin SDK — imzalı Maven yayını ve backend/release devri

**Tarih:** 4 Kasım 2026 · **Paket:** `ai.nords:nordsai-android:0.1.0-alpha.0`

## Şu anki teslim durumu

Yerel Maven/AAR teslimine ek olarak, Gradle PGP imzalama, Central staging repository, dokümantasyon JAR'ı, metadata validation, checksum/PGP doğrulaması, Central bundle oluşturma ve manuel CI akışı hazırdır. Gerçek Gradle publication geçici test anahtarıyla yerel olarak doğrulandı. Sonuç: [verification/central-publishing.json](../verification/central-publishing.json).

**Production anahtarı oluşturulmadı; Central hesabına bağlanılmadı; paket yüklenmedi veya yayımlanmadı.** DNS/hesap, lisans, iletişim ve kalıcı imza anahtarı kullanıcı kararıyla backend/release ekibine bırakılmıştır. Bu rehber SDK'nın çalışması için gereken bir runtime değişikliği değildir.

SDK boyutu imzalama gereğini belirlemez. Android AAR, APK/AAB uygulama imzası taşımaz; müşteri son uygulamasını kendi anahtarıyla imzalar. Maven Central için gereken PGP imzası, indirilen paketin yayıncıdan geldiğinin doğrulanması içindir. SHA-256 tek başına yayıncı imzası değildir.

## Yayın kanalını seçme

- **Kuruluşun HTTPS Maven sunucusu:** Mevcut `build/maven` çıktısı kullanılabilir. Müşteri repository URL'sini ekler. Central hesabı zorunlu değildir. Aynı coordinate'lerin sürüm içerikleri değişmez tutulmalıdır; imzalı Central staging dizini de kendi Maven sunucumuzdan dağıtılabilir.
- **Maven Central:** Müşteri yalnız `mavenCentral()` ile paketi çözebilir. Namespace, geçerli yayıncı metadata'sı, public key ve Central hesabı gerekir.

**Güncel maliyet kararı:** Sonatype'ın 8 Eylül 2026 duyurusu, 1 Ekim 2026'dan itibaren ticari ürün/hizmeti destekleyen SDK'lar için hacimden bağımsız Publisher Pro gereğini açıklıyor. NordsAI hizmetine bağlı bu paket için ekip Central planını Sonatype ile netleştirmelidir. Küçük dosya boyutu, ücretsiz ticari yayın varsayımı sağlamaz. Bu çalışma abonelik satın almaz veya hizmet şartlarını kabul etmez. [Resmî duyuru](https://central.sonatype.org/news/20260908_publisher_tiers_commercial_use/).

## Backend/release ekibinin tamamlayacağı bilgiler

| Bilgi / işlem | Durum ve sorumlu |
| --- | --- |
| Central hesabı ve uygun Publisher planı | Backend/release sahibi açar/yetkilendirir. |
| `ai.nords` namespace | `nords.ai` DNS kontrolüyle doğrulanır. Kontrol yoksa yetkili namespace seçilir ve coordinate değişikliği müşteri rehberlerine uygulanır; sessizce farklı groupId yayımlanmaz. |
| SDK lisansı/şartları ve public HTTPS URL | Ürün sahibi belirler. Mevcut `NOTICE`, sahibin NordsAI şartlarına atıf yapıyor; bu çalışma Apache/MIT lisansı vermiyor. |
| Yayıncı adı ve iletişim e-postası | Backend/release sahibi gerçek bilgileri girer. |
| Kalıcı PGP identity ve public fingerprint | Yetkili release sahibi üretir; private key güvenli saklanır/yedeklenir. |
| Public key erişimi | Sonatype'ın desteklediği keyserver üzerinden erişilebilir hale getirilir. Yerel verification Portal'ın keyserver kontrolünün yerine geçmez. |
| Central user-token username/password | Central Portal'dan üretilir; GitHub environment secret veya yerel secret manager üzerinden verilir. Web login şifresi kullanılmaz. |

Namespace/DNS talimatı: [Sonatype namespace kaydı](https://central.sonatype.org/register/namespace/). PGP gereksinimleri: [Sonatype GPG rehberi](https://central.sonatype.org/publish/requirements/gpg/).

## Build'in ürettiği dosyalar

Gradle publication:

- `nordsai-android-<version>.aar`
- `nordsai-android-<version>-sources.jar` — gerçek Kotlin kaynakları.
- `nordsai-android-<version>-javadoc.jar` — README, NOTICE, event ve privacy müşteri rehberleri. **Otomatik KDoc HTML üretimi değildir; boş placeholder JAR değildir.**
- `.pom` — artifact, dependency, repository/SCM, lisans ve geliştirici bilgisi.
- `.module` — Gradle dependency/variant metadata'sı.
- Beş dosyanın her biri için detached `.asc` PGP imzası ve MD5/SHA-1/SHA-256/SHA-512 checksum'ları.

Central ZIP'inde yalnız tek GAV altındaki bu dosyalar bulunur. `maven-metadata.xml`, test uygulaması/APK, source proje ZIP'i, privacy evidence, local config, token veya private key bulunmaz. Signature dosyalarının gereksiz checksum'ları ZIP'e konmaz. İmzalı yayınların boyutu ve hash'i ilgili build raporunda kayıtlıdır.

## Yerel hazırlık

Gerekenler: mevcut JDK 17 / Android SDK 37 build ortamı, Python 3.11+ ve GnuPG. GnuPG bu makinede kuruldu. Android build sürümleri değiştirilmedi; yeni bir üçüncü taraf Gradle publishing plugin'i eklenmedi.

### 1. Publication metadata

```sh
cp publishing/central.json.example publishing/central.json
```

Dosyadaki dört alanı gerçek bilgilerle doldurun: `license_name`, `license_url`, `developer_name`, `developer_email`. Örnek değerler upload için kabul edilmez. `publishing/central.json` Git'e ve müşteri ZIP'ine alınmaz. CI'da aynı alanların karşılığı environment variable'dır:

| Metadata | Environment variable |
| --- | --- |
| Lisans adı | `NORDS_POM_LICENSE_NAME` |
| Lisans HTTPS URL'si | `NORDS_POM_LICENSE_URL` |
| Yayıncı adı | `NORDS_POM_DEVELOPER_NAME` |
| Yayıncı iletişim e-postası | `NORDS_POM_DEVELOPER_EMAIL` |

Lisans/URL alanlarını doldurmak lisans metni oluşturmaz. Ekip yayımlanabilir şartları önce hazırlamalıdır. Kaynak JAR'ı da public dağıtılacağından bu içerik ayrıca yayın kararı kapsamındadır.

### 2. Kalıcı signing identity

Yetkili release sahibi GnuPG ile parola korumalı bir signing identity oluşturur veya mevcut kurumsal identity'yi kullanır. Örnek komutta gerçek yayıncı adı/e-postası kullanılmalıdır; bu komut çalışma sırasında yürütülmedi:

```sh
gpg --quick-generate-key 'REAL_PUBLISHER_NAME <REAL_EMAIL>' rsa3072 cert,sign 2y
gpg --list-secret-keys --keyid-format long
```

Tam **primary fingerprint** kaydedilir. Public key external bir dosyaya export edilir ve Sonatype'ın GPG rehberindeki yayın adımı tamamlanır. Bu key'i Android APK signing keystore'u veya Apple sertifikasıyla karıştırmayın.

Build yalnız aşağıdaki iki secret'ı environment üzerinden alır:

- `NORDS_SIGNING_KEY`: ASCII-armored secret key; Gradle `useInMemoryPgpKeys` kullanır.
- `NORDS_SIGNING_PASSWORD`: Key'in parolası.

Private key/parola CLI `-P...` argümanına, repo `gradle.properties` dosyasına, Git'e veya chat'e yazılmaz. Secret manager/CI environment kullanılır. Public doğrulama anahtarı ve fingerprint gizli değildir; fingerprint bağımsız doğrulanmış kurumsal kaynaktan alınır. Key backup/revocation/rotation sorumlusu release ekibidir.

### 3. İmzalı bundle oluşturma

Secret'lar environment'ta hazırken:

```sh
python3 tools/central_release.py build \
  --public-key /absolute/path/to/nords-public.asc \
  --fingerprint FULL_PRIMARY_FINGERPRINT
```

Akış `:sdk:publishReleasePublicationToCentralStagingRepository` görevini `-PnordsCentralRelease=true` ile çalıştırır. Staging `build/central-staging` altında yeniden oluşturulur; ordinary `build/maven` repository'si temizlenmez. İmzasız normal local Maven build'i secret gerektirmez.

Çıktılar:

```text
output/central/nordsai-android-0.1.0-alpha.0-central.zip
output/central/verification.json
```

Araç POM alanlarını, GAV dizinini, beş artifact imzasını ve 20 checksum'u denetler. GnuPG geçici, public-only bir keyring kullanır; tam publisher fingerprint'i eşleştirilir. Herhangi bir hata bundle'ın upload edilmesini engeller. Private key public key yerine verilemez. Build configuration cache ve daemon signing akışında kapalıdır.

Ayrı doğrulama:

```sh
python3 tools/central_release.py verify \
  --bundle output/central/nordsai-android-0.1.0-alpha.0-central.zip \
  --public-key /absolute/path/to/nords-public.asc \
  --fingerprint FULL_PRIMARY_FINGERPRINT
```

### 4. Portal validation; sonra public yayın

Namespace, lisans ve yayıncı bilgileri ekipçe tamamlandıktan sonra Central **user token** bilgileri `NORDS_CENTRAL_USERNAME` / `NORDS_CENTRAL_PASSWORD` environment değişkenlerine verilir.

```sh
python3 tools/central_release.py upload \
  --bundle output/central/nordsai-android-0.1.0-alpha.0-central.zip \
  --public-key /absolute/path/to/nords-public.asc \
  --fingerprint FULL_PRIMARY_FINGERPRINT
```

Bu komut **yalnız `USER_MANAGED` deployment oluşturur**. Otomatik public yayın veya `AUTOMATIC` modu yoktur. HTTP redirect'ine credential aktarılmaz; upload hatasında otomatik POST retry yapılmaz. Timeout sonucu belirsizse yeniden upload öncesi Portal'da mevcut deployment kontrol edilir.

Deployment ID `output/central/deployment.json` dosyasına yazılır. Durum sorgusu:

```sh
python3 tools/central_release.py status --deployment-id DEPLOYMENT_UUID
```

Portal `VALIDATED` olduğunda release sahibi exact bundle/hash ve kabulü gözden geçirir; son **Publish** işlemini Portal'da yapar. `VALIDATED`, `PUBLISHED` değildir. Araçta public yayın endpointini çağıran bir komut yoktur. [Portal API ve durumlar](https://central.sonatype.org/publish/publish-portal-api/).

Yayın sonrası temiz müşteri projesinde yalnız `google()` + `mavenCentral()` ile coordinate resolve edilir; local repository kaldırılarak build alınır ve indirilen AAR yayın artifact'iyle karşılaştırılır. Central'da sürümler immutable'dır: aynı version farklı bytes ile yeniden yayımlanmaz. Bu çalışmada runtime değişmediği ve mevcut alpha sürüm Central'a yayımlanmadığı için version artırılmadı; yayın anında ekip version çakışmasını denetlemelidir.

## GitHub Actions

Workflow: [.github/workflows/central-release.yml](../.github/workflows/central-release.yml). Yalnız `workflow_dispatch` ile çalışır; push/tag otomatik upload veya yayın tetiklemez.

GitHub repository'de `maven-central` environment oluşturulur. Variables:

- Yukarıdaki dört `NORDS_POM_*` değeri.
- `NORDS_SIGNING_FINGERPRINT`: tam primary fingerprint.
- `NORDS_SIGNING_PUBLIC_KEY`: ASCII-armored public key.

Secrets:

- `NORDS_SIGNING_KEY`, `NORDS_SIGNING_PASSWORD`.
- Yalnız upload kullanılacaksa `NORDS_CENTRAL_USERNAME`, `NORDS_CENTRAL_PASSWORD`.

Workflow unit test → gerçek signing/staging → PGP/bundle regression → artifact adımlarını çalıştırır. `upload_to_portal=false` varsayılanıdır. `true` seçilirse yalnız USER_MANAGED validation upload yapılır; son yayın Portal'dadır. Private signing key yalnız build adımına, Portal token yalnız upload adımına verilir. Actions commit SHA'ları sabitlenmiştir. Bu çalışma GitHub environment/secrets oluşturmaz veya workflow'u uzaktan çalıştırmaz; Linux CI kabulü ilk yetkili run'da tamamlanır.

## Secret gerektirmeyen regression kabulü

```sh
NORDS_CENTRAL_TEST_BUILD=1 python3 tools/test_central_release.py
```

Bu komut sistem GnuPG keyring'inden ayrı geçici RSA test identity'si/parolası üretir, gerçek Gradle signing'i çalıştırır, gerçek AAR/sources/docs/POM/module bundle'ını doğrular ve negatif testleri yürütür. Private test key cleanup ile silinir. Test metadata'sı açıkça `TEST ONLY` / `.invalid` içerir; upload aracı bunu reddeder. Üretilen test bundle production release değildir.

Kapsam: checksum bozulması, checksum'ları yeniden hesaplanmış değiştirilmiş artifact, yabancı fingerprint, eksik signature, ek dosya/path traversal, yanlış GAV dizini, private-key girdisi, test/placeholder metadata upload engeli, eksik Portal credential ve redirect engeli. HTTP upload modu testinde Portal **mock** edilir; gerçek hesap/namespace/keyserver doğrulaması yapılmaz.

Önceki `releases/*.zip` teslimleri yeniden yazılmadı. Yeni publication build çıktıları `output/` altındadır. SDK'nın eski cihaz kabul raporları yeni yayın pipeline'ı/CI/production backend kabulü gibi sunulmaz. Maven Central yayını ile backend staging entegrasyonu ayrı kabul işleridir.

## Resmî kaynaklar

- [Central artifact/POM/signature gereksinimleri](https://central.sonatype.org/publish/requirements/)
- [Gradle signing plugin](https://docs.gradle.org/current/userguide/signing_plugin.html)
- [Namespace doğrulama](https://central.sonatype.org/register/namespace/)
- [Portal API](https://central.sonatype.org/publish/publish-portal-api/)
- [Ticari yayıncı koşulları](https://central.sonatype.org/news/20260908_publisher_tiers_commercial_use/)
