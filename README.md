# Simple TV Launcher

لانچر خیلی ساده برای Android TV با سه سطر:

- **سطر اول – برنامه‌ها:** با کاشی «افزودن / حذف برنامه» برنامه‌ها را انتخاب کنید. کلیک = اجرا، **کلیک طولانی = صفحه App info** (Force stop، Clear data، Uninstall، …).
- **سطر دوم – کانال‌های IPTV:** با کاشی «افزودن کانال» کانال‌ها را از فهرست آماده ایرانِ iptv-org (`https://iptv-org.github.io/iptv/countries/ir.m3u`)، از کانال‌های سوئدی SVT (SVT1، SVT2، SVT Barn/SVT24 و Kunskapskanalen با آدرس رسمی خود SVT؛ فقط از داخل سوئد پخش می‌شوند، چون نسخه‌های فهرست iptv-org برای این کانال‌ها مرده یا قفل منطقه‌ای‌اند)، از فهرست سوئدِ iptv-org، از هر پلی‌لیست m3u با وارد کردن آدرسش، یا به‌صورت تک‌کانال با نام و آدرس استریم اضافه کنید. در فهرست کانال‌ها جستجو و انتخاب چندتایی هست و برداشتن تیک یعنی حذف از سطر. کلیک = پخش تمام‌صفحه داخل خود لانچر؛ هنگام پخش چپ/راست و Channel +/- کانال قبلی و بعدی، OK توقف/ادامه و برگشت بازگشت به صفحه اصلی است. **کلیک طولانی روی کانال = جابه‌جایی (با چپ/راست و OK)، ویرایش نام و آدرس، یا حذف.**
- **سطر سوم – ورودی‌ها:** با کاشی «افزودن / حذف ورودی» ورودی‌هایی مانند HDMI 1 / HDMI 2 را از `TvInputManager` اضافه کنید. کلیک = رفتن به آن ورودی، کلیک طولانی = حذف از صفحه. کاشی‌های این سطر نصف ارتفاع دو سطر دیگرند تا هر سه سطر در یک صفحه دیده شوند.
- **نوار بالا:** ساعت و تاریخ، و دکمه باز کردن تنظیمات اندروید.
- **آخرین انتخاب** (کاشی‌ای که فوکوس داشت) ذخیره می‌شود و هنگام برگشت به صفحه اصلی دوباره انتخاب می‌شود.

## دریافت APK

هر push روی `main` با GitHub Actions بیلد می‌شود. فایل `SimpleTvLauncher.apk` در Release با نام **latest** و همچنین در Artifacts همان اجرا قرار می‌گیرد.

## نصب و پیش‌فرض کردن

```bash
adb connect <TV_IP>
adb install -r SimpleTvLauncher.apk
```

روی بیشتر Android TV ها بعد از زدن دکمه Home انتخاب لانچر پرسیده می‌شود.
روی Google TV / Android TV جدید این گزینه وجود ندارد؛ باید لانچر اصلی را غیرفعال کنید (برگشت‌پذیر با `pm enable`):

```bash
# Google TV
adb shell pm disable-user --user 0 com.google.android.apps.tv.launcherx
adb shell pm disable-user --user 0 com.google.android.tungsten.setupwraith
# Android TV (قدیمی‌تر)
adb shell pm disable-user --user 0 com.google.android.tvlauncher
```

## نکته درباره ورودی‌ها

سوییچ به HDMI با `Intent.ACTION_VIEW` و `TvContract.buildChannelUriForPassthroughInput()` انجام می‌شود؛ این روش استاندارد اندروید TV است و اپ «TV / Live TV» سازنده آن را باز می‌کند. روی باکس‌هایی که ورودی HDMI ندارند (مثل Chromecast یا Mi Box) لیست ورودی‌ها خالی است.
