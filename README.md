# Blockium Launcher

Blockium, Minecraft: Java Edition için masaüstü başlatıcıdır. Kurulum (instance) oluşturur,
mod ve mod paketi kurar, dünyaları yönetir, Blockium hesabıyla giriş yapar ve VIP üyelik,
pelerin, kanat gibi kozmetikleri oyuna uygular.

- İndirme ve hesap: [blockium.com.tr](https://blockium.com.tr)
- Discord: [discord.gg/blockium](https://discord.gg/blockium)
- Kaynak kodu: bu depo

Bu depo, Blockium launcher'ının kendi kaynak kodudur. Blockium, Modrinth'in resmi
uygulaması değildir; Modrinth App (Theseus) kaynak kodundan GPL-3.0 lisansı altında
uyarlanmıştır (aşağıdaki [Lisans ve atıf](#lisans-ve-atıf) bölümüne bakın).

## Yapı

| Bölüm | Dizin | Açıklama |
| --- | --- | --- |
| Masaüstü uygulaması | `apps/app` | Tauri (Rust) kabuğu; komutlar, derleme ve paketleme |
| Arayüz | `apps/app-frontend` | Vue 3 arayüzü (derlenip uygulamaya gömülür) |
| Çekirdek kütüphane | `packages/app-lib` | İndirme, kurulum, hesaplar, kozmetikler |
| Kozmetik ajanı | `packages/app-lib/java-agent` | Oyuna enjekte edilen Java ajanı (skin, pelerin, kanat) |
| Minecraft Java sınıfları | `packages/app-lib/java` | Sürüm başlatma ve yama (patch) Java kodu |
| Paylaşılan paketler | `packages/` | Arayüz bileşenleri, API istemcisi, yardımcılar |

Çalışma alanında ayrıca `apps/labrinth`, `apps/meta-generator`, `apps/app-playground` ve
Rust çalışma alanının ihtiyaç duyduğu `packages/*` sandıkları bulunur.

## Geliştirme

Gerekenler: Node.js 24+, pnpm 12+, Rust 1.95+ (`rust-toolchain.toml`), JDK 21 (Java
ajanı ve Minecraft sınıfları Gradle ile derlenir) ve Windows'ta MSVC derleme araçları
ile WebView2.

```sh
pnpm install
pnpm --filter @modrinth/app-frontend run build
cargo build --release -p theseus_gui
```

`packages/app-lib/build.rs`, derleme sırasında `.env` dosyasını okur ve değerleri
`env!` makrolarıyla koda gömer; bu yüzden `packages/app-lib/.env` depoda tutulur
(yalnızca herkese açık Blockium ve Modrinth API adreslerini içerir). Derleme ayrıca
`packages/app-lib/java` ve `packages/app-lib/java-agent` içindeki Gradle projelerini
çalıştırır; ajanın derlenmiş hali `packages/app-lib/java-agent/blockium-agent.jar`
olarak kopyalanır ve çalıştırılabilir dosyaya gömülür.

`apps/app/tauri.conf.json` içinde güncelleme (updater) ve reklam (ads) yetenekleri
kapalıdır; Blockium oturumları yalnızca Blockium sitesine gönderilir.

### Kozmetik ajanı hakkında

Ajan, Java 8 bayt koduna derlenir (sınıf sürümü 52) ve ASM 9.8 kullanır. Oyundaki
sınıf adlarını MCP (1.8–1.12), SRG (1.13–1.20.x), Intermediary (Fabric) ve Official
(1.21+) tabloları üzerinden çözer; `LambdaMetafactory` ile üretilen sınıfları ve
ModLauncher/Knot gibi sınıf yükleyicilerini köprüler.

Gerçek oyun oturumlarında doğrulanmış durum (geliştirme günlüklerine göre):

| Sürüm / yükleyici | Java | Sonuç |
| --- | --- | --- |
| Vanilla 1.8 ve 1.8.9 | 8 | Skin, pelerin ve kanat yamaları geçti; kanat çizildi |
| Vanilla 1.21.11 | 21 | FUTURE işlem hattı yamaları geçti; doku yüklendi, kanat çizildi |
| Fabric 1.21.8 | 21 | Knot köprüsü ve MODERN işlem hattı geçti; doku yüklendi, kanat çizildi |
| Vanilla 1.7.10 | 8 | Skin ve pelerin çalıştı; kanat için `mainModel` alan geri dönüşü eklendi (yeniden oyun içi test bekliyor) |

Forge / NeoForge (tüm sürümler), Java 25 / Minecraft 26.x ve 1.12.2, 1.16.5, 1.20.1 gibi
ara sürümler yalnızca kod ve birim testleriyle hedeflenmiştir; gerçek oyun oturumunda
henüz doğrulanmamıştır. İlk çalıştırmada eşleme tablosu indirilemezse ajan o sürüme
bağlanamaz.

## Bu depoda neler yok

Kaynağın derlenmesine girmeyen veya bize ait olmayan öğeler depoya dahil edilmedi:

- Derleme çıktıları ve bağımlılıklar: `node_modules`, `target`, `.turbo`, `dist`,
  Gradle `build`/`.gradle` klasörleri
- Yerel ortam dosyaları: `.env.local`, `.env.prod`, `.env.staging` gibi dosyalar
  (`packages/app-lib/.env` hariç; bkz. Geliştirme)
- Modrinth'in web sitesi (`apps/frontend`), dokümantasyon sitesi (`apps/docs`),
  Modrinth blog medyası (`packages/blog/public`) ve yedek/çalışma klasörleri
- Modrinth marka kapak görselleri (`.github/assets/`, `.idea/icon.svg`, kullanılmayan
  Modrinth görselleri) ve `packages/moderation` (başlatıcı tarafından kullanılmaz)

`packages/modrinth-sandbox/agent/obfuscation/mappings.tar.zst` (CC0 lisanslı Minecraft
eşleme arşivi) yalnızca araştırma betiği `generate.py` için gereklidir; derlemeye girmez.

## Lisans ve atıf

Bu depodaki Blockium kaynak kodu, GNU Genel Kamu Lisansı sürüm 3 (GPL-3.0-only) altında
lisanslanmıştır; tam metin [LICENSE](./LICENSE) dosyasındadır. Her paketin kendi lisansı
için ilgili klasördeki `LICENSE`, `LICENSE.txt` ve `COPYING.md` dosyalarına bakın
(`packages/modrinth-sandbox` MIT OR Apache-2.0, `packages/api-client` gibi bazı paketler
farklı lisanslara sahiptir).

Bu proje Modrinth App (Theseus) kaynak kodundan uyarlanmıştır:

- Modrinth App / Theseus ve monorepo bileşenleri: Copyright Rinth, Inc. ve Modrinth
  katkıcıları, GPL-3.0 — <https://github.com/modrinth/code>
- Blockium'a özgü değişiklikler: Blockium ekibi

"Modrinth", Modrinth logosu (wrench-in-labyrinth) ve ilgili marka öğeleri Rinth, Inc.'in
tescilli markalarıdır ve bu lisans kapsamında verilmez. Bu depo Modrinth veya Rinth, Inc.
tarafından onaylanmamıştır ya da desteklenmemektedir.

## Güvenlik

Bir güvenlik açığı bulduysan lütfen herkese açık bir konu (issue) açmadan önce
[Discord](https://discord.gg/blockium) üzerinden bize ulaş.
