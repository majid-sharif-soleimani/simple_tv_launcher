# Simple TV Launcher

لانچر خیلی ساده برای Android TV با دو سطر:

- **سطر اول – برنامه‌ها:** با کاشی «افزودن / حذف برنامه» برنامه‌ها را انتخاب کنید. کلیک = اجرا، **کلیک طولانی = صفحه App info** (Force stop، Clear data، Uninstall، …).
- **سطر دوم – ورودی‌ها:** با کاشی «افزودن / حذف ورودی» ورودی‌هایی مانند HDMI 1 / HDMI 2 را از `TvInputManager` اضافه کنید. کلیک = رفتن به آن ورودی، کلیک طولانی = حذف از صفحه.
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
