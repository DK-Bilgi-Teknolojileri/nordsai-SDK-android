# Unity / React Native / Swift / Kotlin ortak sözleşmeleri

<!-- nordsai-shared-backend-contract:start -->
> **11 Kasım 2026 — Ortak backend contract paketi 1.0.0:** Unity, React Native, Swift ve Kotlin için backend'e verilecek güncel sözleşme [ortak devir giriş sayfasındadır](../docs/shared-backend-contract.md).
> Bu belgedeki platform/ürün ayrıntıları korunur; backend wire/API sözleşmesinde birleşik paket önceliklidir. Eski “tek ana rehber” ve endpoint durum ifadeleri ilgili tarihin kaydıdır. Yerel client şemaları bütün ailelerin server validator'ı olarak kullanılmamalıdır.
<!-- nordsai-shared-backend-contract:end -->

Protocol1, mobil event schema3, usage1, feature config/catalog1. Unity schema1/2 korunur. Mobil aile enum'u react_native | ios_swift | android_kotlin'dir. Kotlin platformu Android'dir; platform SDK ailesi değildir.

- batch.schema.json: ortak batch/event/typed attribute/usage şeması.
- receipt.schema.json: durable commit sonrası tam ACK. JSON şeması tek başına gönderilen ID kapsamını veya retryable/code semantiğini doğrulamaz; istemci ek kontrol uygular.
- features.schema.json: mobil tam feature snapshot. Scope/revision immutability ve modül bağımlılıkları istemci/backend tarafından ayrıca doğrulanır.
- capabilities.json: panel ortak modül kataloğu; Kotlin0.1.0-alpha.0 eklenmiştir.
- openapi.json: SDK config ve batch API'leri, Kotlin query enum eki.
- config.schema.json / features.unity.schema.json: Unity kolunun mevcut referansları.
- examples/batch-kotlin.json: gerçek Android emulator encoder çıktısı; fixture key/kimlikler test verisidir.
- source.json: incelenen kaynak commitleri ve gerçek çalışma ağacı SHA-256 değerleri; uygulanan eklerin özeti.

Referans depolardaki dosyalar değiştirilmedi. Bu paketteki sözleşmeler backend/panel geliştiricisine aktarılmalıdır. Şirket API'sinde route'ların var olduğu iddia edilmez. docs/backend-panel-handoff.md entegrasyon ve migration rehberidir. privacy/ ayrı authenticated evidence ve rights sözleşmelerini taşır.

Doğrulama: `.venv/bin/python tools/validate_contracts.py` ve `.venv/bin/python tools/test_collector.py`. Usage cumulative aritmetiği ve günlük toplamlar JSON schema'nın dışında ayrıca kontrol edilir.
