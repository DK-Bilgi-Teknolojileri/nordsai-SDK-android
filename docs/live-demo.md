# Görünür emülatör → yerel sunucu → Event Debug demosu

2 Kasım 2026. Android Studio Running Devices içinde API37 emülatörü ve `ai.nords.sample` uygulaması açıldı. İlk aşamada izinsiz uygulama kimlik/session/event üretmedi; ayrı `output/live-demo.sqlite` veritabanını kullanan panel0event gösterdi. Önceki test veritabanı korundu.

Uygulamada yalnız Analitik seçildi ve Gizlilik tercihlerini kaydet düğmesine basıldı. `tools/live_demo_evidence.py`, uygulamanın private preference/SQLite alanından SDK'nın gerçekten oluşturduğu decision ve installation değerini okuyup **yalnız privacy evidence** kaydını fixture-subject test kimliğiyle authenticated local endpoint'e gönderdi. Bu yardımcı analytics event üretmez veya ingest endpoint'ine event göndermez. Bu, production'da müşterinin authenticated host evidence outbox'ının yapacağı adımdır.

Ardından görünür uygulamadaki **Ekran ve aksiyon kaydet**, sonra **Kuyruğu gönder / ACK doğrula** düğmesine basıldı. Android SDK'nın gönderdiği aşağıdaki kayıtlar hem HTTP panel yanıtında hem collector'ın kalıcı SQLite dosyasında doğrulandı:

| Event | Değer | Event ID |
| --- | --- | --- |
| screen_view | demo.home | 71e1378b-1a38-4a30-835a-b28e0ca45dc1 |
| action | demo.button | a65e13b0-86a8-4886-8d2c-f3aaf15066fd |

Ortak installation: `3d8f8f60-9d26-420d-aca4-79a071d3030d`.
Ortak session: `c1efbeab-a003-4ddd-8443-1d8b851443e6`.
SDK ailesi android_kotlin, platform Android, app test-app, environment development.

Uygulama ACK sonrası kuyruk0, gönderim idle, config ready/revision1 ve depo OK gösterdi. Panelde aynı iki etkileşim, session_start ve app_open görünür. Otomatik cumulative session_activity eventleri de collector'da kalıcıdır; okunabilir panel bunları varsayılan olarak gizler, checkbox veya ham yanıt bölümüyle gösterir. Toplam event sayacı uygulama ön planda kaldıkça artar.

Kanıtlar `verification/live-demo/` altındadır:

- emulator.png: Android Studio'nun Take Screenshot → Save işlemiyle alınan gerçek cihaz ekranı.
- panel.jpg: canlı yerel sayfanın browser screenshot'ı.
- privacy-evidence.json: gerçek karar, installation ve fixture ACK; helper analytics count0.
- result.json: kalıcı SQLite ve HTTP event eşleşmesi, gerçek event gövdeleri.

Panel: http://127.0.0.1:8765 . Bu yerel contract fixture'ıdır; şirket production paneli değildir. `tools/panel.html` yalnız collector'dan gelen gerçek veriyi render eder. Event tablosu, SDK filtresi ve ham gövde görünümü sunar; ham eventler tarayıcıya yapay olarak eklenmedi.

## Tekrar çalıştırma

Collector'ı8765portunda ayrı, boş bir fixture DB ile başlatın; önceki dosyayı silmek yerine yeni dosya adı kullanın. Emulator için `adb reverse tcp:8765 tcp:8765` ayarlayın. Android Studio'da sample run configuration'ı çalıştırın; Analitik iznini kaydedin. İlk grant sonrasında `.venv/bin/python tools/live_demo_evidence.py` çalıştırın ve uygulamadaki event/gönderim düğmelerine basın. Aynı karar için helper tekrar çağrısı idempotent'tir; başka kararın head'ini aşmaya çalışırsa409verir. Gerçek müşteride bu araç yerine authenticated host evidence outbox uygulanır.
