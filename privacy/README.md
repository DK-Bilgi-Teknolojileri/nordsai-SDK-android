# Ortak privacy v1 — Android Kotlin eki

<!-- nordsai-shared-backend-contract:start -->
> **11 Kasım 2026 — Ortak backend contract paketi 1.0.0:** Unity, React Native, Swift ve Kotlin için backend'e verilecek güncel sözleşme [ortak devir giriş sayfasındadır](../docs/shared-backend-contract.md).
> Bu belgedeki platform/ürün ayrıntıları korunur; backend wire/API sözleşmesinde birleşik paket önceliklidir. Eski “tek ana rehber” ve endpoint durum ifadeleri ilgili tarihin kaydıdır. Yerel client şemaları bütün ailelerin server validator'ı olarak kullanılmamalıdır.
<!-- nordsai-shared-backend-contract:end -->

Decision ve evidence gövdeleri Swift/RN/Unity privacy1 ile aynıdır. Rights request sdk_name enum'una android_kotlin eklenmiştir. SDK nords_privacy_id attribute'unu kendisi yazar; host bu alanı değiştiremez.

SDK authenticated evidence veya rights isteği göndermez. updatePrivacy sonucu host outbox'a yazılır; makeDataRightsRequest yalnız gövde oluşturur. Android tracking authorization not_applicable'dır. Tam host akışı: ../docs/privacy-integration.md ve ../docs/backend-panel-handoff.md.

Yerel fixture /v1/privacy-decisions ve /v1/privacy-requests yollarında sadece `Authorization: Bearer fixture-subject` test kimliğini kullanır. Bu gerçek kullanıcı kimlik doğrulaması değildir ve production'da kullanılmaz. Fixture kanıtları verification/customer-privacy-wire.json ve collector test raporundadır.

Android alan/modül envanteri data-inventory.json içindedir; upstream çoklu SDK envanteri upstream-data-inventory.json olarak ayrıca korunur. iOS privacy manifest veya ATT framework Android paketine taşınmaz.
