# ذهن‌یار (ZehnYar) — راهنمای معماری، پیکربندی و ساخت پروژه

اپلیکیشن اندرویدی مدیریت کارها، یادآورها، یادداشت‌ها و برنامه‌ریزی هوشمند روزانه با پشتیبانی کامل از زبان فارسی محاوره‌ای، RTL و تقویم شمسی (جلالی).

## ساختار و معماری پروژه

- **زبان و رابط کاربری:** Kotlin + Jetpack Compose (Material 3)
- **دیتابیس محلی (Offline-First):** Room (`AppDatabase` نسخه ۵ با Migrationهای غیرمخرب `1 -> 2 -> 3 -> 4 -> 5`)
- **همگام‌سازی و احراز هویت:** Firebase Authentication (Google Sign-In via Jetpack Credential Manager) + Cloud Firestore + App Check
- **سیستم یادآور و زمان‌بندی:** `AlarmManager` + `BroadcastReceiver` + `WorkManager` (`ReminderReconciliationWorker`, `CloudSyncWorker`)
- **هوش مصنوعی و صوت:**
  - موتور آفلاین درک زبان فارسی (`OfflinePersianNlpEngine` و `PersianTextNormalizer`)
  - تبدیل گفتار به متن آفلاین فارسی (Vosk)
  - لایه Agent وظیفه‌محور و پشتیبانی از Firebase AI Logic / سرویس‌دهنده‌های اختیاری کاربر

## پیش‌نیازهای Build و پیکربندی محلی

### ۱. تنظیمات Firebase و Google Sign-In (`google-services.json`)
- پلاگین Google Services روی `app/build.gradle.kts` با استراتژی `MissingGoogleServicesStrategy.WARN` تنظیم شده است تا در نبود `google-services.json` نیز قابلیت‌های آفلاین و Build محلی بدون خطا اجرا شوند.
- در محیط رسمی/تولید، فایل واقعی `app/google-services.json` حاوی `oauth_client` از نوع Web (Client Type `3`) است که Resource با نام `default_web_client_id` را تولید می‌کند.
- کد ورود با گوگل (`AuthScreen.kt`) از طریق `resolveWebClientId(context)` به‌صورت پویا وجود `default_web_client_id` را بررسی می‌کند و در صورت نبود پیکربندی، بدون Crash به کاربر پیام راهنما نمایش می‌دهد و حالت آفلاین برنامه همچنان قابل استفاده است.

### ۲. امضای Debug و Release (`Signing Configs`)
- پیکربندی `debugConfig` در `app/build.gradle.kts` از `debug.keystore` در ریشه پروژه استفاده می‌کند (که در محیط ساخت به‌صورت خودکار یا از طریق ابزارهای استاندارد اندروید ایجاد می‌شود).
- پیکربندی `release` از متغیرهای محیطی `KEYSTORE_PATH`، `STORE_PASSWORD` و `KEY_PASSWORD` استفاده می‌کند؛ هیچ فایل Keystore یا رمز عبوری را در مخزن Git ذخیره نکنید.

### ۳. کلیدها و Secrets
- کلیدهای حساس مربوط به محیط ساخت باید در پنل Secrets یا فایل محلی `.env` (خارج از Git، مطابق `.env.example`) قرار داده شوند.
- کلیدهای API اختیاری کاربر در زمان اجرا توسط `SecureKeyVault` و رمزنگاری سخت‌افزاری `AndroidKeyStore` (`AES/GCM/NoPadding`) ذخیره می‌شوند و هرگز به صورت متن ساده یا Base64 روی دیسک نوشته نمی‌شوند.

## دستورات ساخت، آزمایش و بررسی کیفیت

```bash
# اجرای تمام تست‌های واحد و Robolectric (شامل Phase 1, 2, 3 و Migrationها)
./gradlew :app:testDebugUnitTest

# ساخت APK دیباگ
./gradlew :app:assembleDebug

# اجرای تحلیل استاتیک Android Lint
./gradlew :app:lintDebug

# تست قوانین امنیتی Firestore روی Firebase Emulator
firebase emulators:exec --only firestore "node --test firestore.test.js"
```
