<div dir="rtl" align="center">

# اتر

پیام‌رسان فارسی برای اندروید با گفت‌وگوی خصوصی و گروهی، پیام صوتی و تماس تصویری

<a href="docs/screenshots/fa/auth-dark.webp"><img src="docs/screenshots/fa/auth-dark.webp" width="23%" alt="خوشامدگویی اتر در شب"></a>
<a href="docs/screenshots/fa/home-light.webp"><img src="docs/screenshots/fa/home-light.webp" width="23%" alt="گفت‌وگوها و داستان‌ها در روز"></a>
<a href="docs/screenshots/fa/chat-dark.webp"><img src="docs/screenshots/fa/chat-dark.webp" width="23%" alt="پیام‌ها و یادداشت صوتی"></a>
<a href="docs/screenshots/fa/calls-dark.webp"><img src="docs/screenshots/fa/calls-dark.webp" width="23%" alt="تماس صوتی و ابزارهای تماس"></a>

[خوشامدگویی در روز](docs/screenshots/fa/auth-light.webp) · [گفت‌وگوها در شب](docs/screenshots/fa/home-dark.webp) · [پیام‌ها در روز](docs/screenshots/fa/chat-light.webp) · [تماس با پوستهٔ روشن](docs/screenshots/fa/calls-light.webp)

</div>

<div dir="rtl">

این تصاویر از اجرای رابط اندروید در محیط آزمون گرفته شده‌اند. نام‌ها، پیام‌ها و زمان تماس فقط برای نمایش در آزمون هستند. نسخهٔ قابل نصب با دفترچهٔ مخاطبان و تاریخچهٔ خالی شروع می‌شود.

## تجربهٔ کاربری

- نوشته‌ها و چیدمان برنامه فارسی و راست‌به‌چپ‌اند. نام مخاطب، متن پیام، نام پرونده و نشانی پیوند همان‌طور که کاربر وارد کرده نمایش داده می‌شوند.
- دکمهٔ میانی پایین صفحه گفت‌وگوی تازه‌ای باز می‌کند. با لمس خورشید یا ماه در سربرگ، پوسته عوض می‌شود. با کشیدن فهرست به بالا، سربرگ جمع می‌شود تا جای بیشتری برای پیام‌ها بماند.
- اطلاعات ورود روی دستگاه با کلید اندروید محافظت می‌شود. تا وقتی نشست معتبر است، کاربر برای بازگشت به برنامه به رمز دوباره نیاز ندارد. قفل اختیاری و تأیید هویت روی دستگاه تازه همچنان برقرارند.
- هنگام تماس، برنامه سرعت ارسال و میزان از دست رفتن بسته‌ها را می‌سنجد. با افت کیفیت شبکه، تصویر سبک‌تر می‌شود و در وضعیت بحرانی صدا اولویت دارد. با بهتر شدن ارتباط، کیفیت تصویر به‌تدریج بالا می‌رود. قطع کامل اینترنت می‌تواند به پایان تماس منجر شود.
- تصویرهای روز و شب و قلم [وزیرمتن](core/designsystem/src/main/assets/licenses/Vazirmatn-OFL.txt) همراه برنامه نصب می‌شوند.

## ساخت و آزمون

برای ساخت برنامه به کیت توسعهٔ جاوا ۲۱ و ابزارهای اندروید ۳۵ نیاز دارید. حداقل نسخهٔ پشتیبانی‌شده اندروید ۸ است. برای کار روی سرور، نسخهٔ گو را از [پروندهٔ وابستگی‌ها](backend/go.mod) بگیرید.

</div>

```sh
git clone https://github.com/shahrdazri-ctrl/video-call.git
cd video-call
python3 scripts/verify_persian.py
./gradlew :app:assembleDebug
./gradlew testDebugUnitTest :core:common:test :core:proto:test verifyModuleBoundaries
(cd backend && go test -race ./... && go vet ./...)
```

<div dir="rtl">

خروجی آزمایشی در مسیر <code dir="ltr">app/build/outputs/apk/debug/</code> قرار می‌گیرد. نشانی پیش‌فرض مخصوص شبیه‌ساز است. برای اتصال به سرور آزمایشی، دامنه و گواهی معتبر آن را مطابق [راهنمای آماده‌سازی](docs/RELEASE_CHECKS.md) تنظیم کنید.

آزمون یکپارچه با داکر سرویس‌های محلی را بالا می‌آورد، دو حساب موقت می‌سازد و تبادل پیام رمز‌شده، ادامهٔ بارگذاری و برقراری ارتباط اولیهٔ تماس را بررسی می‌کند. در پایان، محیط آزمایش پاک می‌شود.

</div>

```sh
scripts/run_e2e_stack.sh
```

<div dir="rtl">

## پیش از انتشار

کد این مخزن به‌تنهایی یک سرویس عمومی فعال ایجاد نمی‌کند. پیش از انتشار، پیکربندی سرور، کلید امضا، تحویل پیامک، اعلان پس‌زمینه و تماس میان دو گوشی را بررسی کنید. محتوای پیام و رسانهٔ تماس رمزگذاری می‌شوند. سرور برای مسیریابی به بخشی از فراداده و اطلاعات راه‌اندازی تماس دسترسی دارد.

[آماده‌سازی نسخه و آزمون روی گوشی](docs/RELEASE_CHECKS.md) · [معماری](ARCHITECTURE.md) · [امنیت و محدودیت‌ها](SECURITY.md) · [آزمون اینترنت کم‌سرعت](LOW_BANDWIDTH_BENCHMARKS.md) · [نتایج ساخت](https://github.com/shahrdazri-ctrl/video-call/actions)

</div>
