# E&M IPTV Player Pro

[English](#english) | [فارسی](#persian)

---

<a name="english"></a>
## English

A modern, cinematic Android TV & Tablet IPTV client built with Kotlin, Room, and Media3 ExoPlayer, featuring a dark glassmorphic UI (`#0B0D12`), full RTL support, and Vazirmatn typography.

### Features
- **Xtream Codes API Integration**: Fast login and full playlist synchronization (Live TV, Movies, Series, and EPG).
- **Cinematic Smart TV UI**: Apple TV+ / Stremio-inspired dark interface with smooth D-pad focus animations and skeleton loaders.
- **Live TV & 16:9 Mini Preview**: 3-column layout (Categories, Channels, Live Preview + EPG), favorite channels, and automatic stream reconnection.
- **Movies & Series (VOD)**:
  - Detailed metadata, cast, ratings, and season/episode browser.
  - **Watched Indicators & Progress Bar** on series episodes.
  - **Resume Playback** (`ادامه پخش`) & **Play from Start** (`پخش از ابتدا`) for movies and episodes.
  - **Last Seen** section with individual item removal.
- **Favorites System**: Add/remove favorites across Live TV, Movies, and Series (preserved across playlist refreshes).
- **Advanced Media3 Player**: Custom TV & Touch OSD, 10s seek, aspect ratio switching, audio/subtitle track selection, and quick channel drawer.

### Tech Stack
- **Language**: Kotlin
- **UI**: Android XML Views, Material Components, Leanback, Vazirmatn Font
- **Media**: AndroidX Media3 (ExoPlayer, HLS, DASH, RTSP, OkHttpDataSource)
- **Data**: Jetpack Room, Retrofit2, OkHttp3, Gson, Coil
- **Min SDK**: 24 (Android 7.0) | **Target SDK**: 36 (Android 16)

### Build from Source
```bash
./gradlew assembleDebug
# or for release
./gradlew assembleRelease
```

### Download APK
Download the latest release APK from the [Releases](../../releases) page.

---

<a name="persian"></a>
## فارسی

یک پلیر مدرن و سینمایی **IPTV** برای **اندروید تی‌وی (Android TV)** و تبلت، ساخته‌شده با کاتلین، Room و Media3 ExoPlayer همراه با رابط کاربری تیره و شیشه‌ای (`#0B0D12`)، پشتیبانی کامل از چیدمان راست‌به‌چپ (RTL) و فونت **وزیرمتن (Vazirmatn)**.

### امکانات
- **پشتیبانی از Xtream Codes API**: ورود سریع و همگام‌سازی کامل شبکه‌های زنده، فیلم‌ها، سریال‌ها و راهنمای پخش (EPG).
- **طراحی سینمایی مخصوص تلویزیون**: الهام‌گرفته از Apple TV+ و TiviMate با انیمیشن‌های نرم فوکوس ریموت و اسکلتون لودر هنگام بارگذاری.
- **بخش پخش زنده (Live TV)**: چیدمان ۳ ستونی RTL (دسته‌بندی‌ها، لیست شبکه‌ها، پیش‌نمایش زنده ۱۶:۹ و EPG) همراه با اتصال مجدد خودکار استریم.
- **فیلم‌ها و سریال‌ها**:
  - نمایش پوستر، امتیاز، خلاصه داستان، بازیگران، فصل‌ها و قسمت‌ها.
  - **مشخص کردن قسمت‌های دیده‌شده** و نوار پیشرفت تماشا روی کارت قسمت‌ها.
  - **ادامه پخش از آخرین نقطه** (`ادامه پخش`) و دکمه شرطی **پخش از ابتدا** برای فیلم‌ها و سریال‌ها.
  - بخش **Last Seen** برای دسترسی سریع به آخرین موارد دیده‌شده با امکان حذف تکی.
- **علاقه‌مندی‌ها**: امکان افزودن و حذف علاقه‌مندی در هر سه بخش پخش زنده، فیلم و سریال (با حفظ لیست پس از به‌روزرسانی).
- **پلیر پیشرفته Media3**: کنترلر اختصاصی ریموت و لمسی، جلو/عقب بردن ۱۰ ثانیه‌ای، تغییر نسبت تصویر، انتخاب ترک صدا و زیرنویس، و لیست سریع شبکه‌ها.

### ساخت پروژه
```bash
./gradlew assembleDebug
```

### دانلود فایل نصب (APK)
آخرین نسخه آماده نصب را از بخش [Releases](../../releases) دریافت کنید.
