# Dört SDK için ortak backend contract devri

11 Kasım 2026 · Contract paketi **1.0.0** · Protocol **1**

Backend geliştiricisine verilecek tek birleşik paket Unity, React Native, Swift ve Kotlin'i kapsar.

- [Ortak paketin yerel README'si](../../nordsai-backend/contracts/sdk-shared/1.0.0/README.md)
- [Backend geliştiricisine gönderilecek ZIP](../../nordsai-backend/deliverables/nordsai-sdk-backend-contracts-1.0.0.zip)
- [Backend reposundaki sürümlü kaynak](https://github.com/DK-Bilgi-Teknolojileri/nordsai-backend/tree/main/contracts/sdk-shared/1.0.0)

GitHub bağlantısı backend reposundaki bu değişiklikler push edildikten sonra görünür; doğrudan teslim için hazırlanan ZIP kullanılabilir. SDK reposu tek başına klonlandıysa kardeş repo bağlantısı yerine ZIP veya yayımlanmış GitHub kaynağı açılır.

Paket; tek OpenAPI, Unity1/2 + mobil3 batch union, family'ye uygun receipt/feature şemaları, dört aileyi kapsayan katalog, privacy karar/evidence/rights şemaları, sentetik örnekler, kabul matrisi ve commit/SHA-256 manifesti içerir. Backend doğrulaması için bu sürümlü paket esas alınır.

Bu reponun kendi `contracts/` dosyaları client üretimi ve platform testleri için korunmuştur; bütün platformları tanıyan server validator'ı oldukları varsayılmaz. Özellikle eski RN/Swift family enum'ları birleşik backend kapsamını daraltmamalıdır. SDK runtime, header, event isimleri ve schema numaraları bu devirde değiştirilmedi.

Eski backend planları ve platform devirleri ürün/entegrasyon ayrıntılarının tarihsel referanslarıdır. API/wire sözleşmesi konusunda bu paket önceliklidir. SDK testlerinin geçmesi şirket backend endpoint'lerinin deploy edildiğini veya production kabulünün tamamlandığını göstermez.
