# Vietnamese source verification — 2026-12-01

Device: ADB `5ce81264`, OPPO CPH2173 (Find X3 Pro), Mihon 0.20.1 installed for testing.

## Release candidates

- ZetTruyen 1.4.15: updated canonical host from `www.zettruyen4.com` to `www.zettruyen6.com`. Verified source list, visible thumbnails, details, 321 chapters for `Trở Về Làm Đại Lão Thời Mạt Thế`, and reader opening a 61-page chapter on the device. Reader page 1 includes site banners; this alone does not establish all 61 pages are correct. No cross-source requests were added.
- HamTruyen 1.4.8: migrated obsolete `/top/views`, `/top/new` and old proxy handling to the current site's `/vi`, `/vi/comic/{slug}`, and `/api/proxy-image` contract. Popular/latest/search/pagination use that site's own HTML. ADB verified visible covers, details and 11 chapters for `Tòa Tháp Của Chúa`, and reader opening chapter 648 with 135 pages and a rendered image. The site's embedded chapter data itself contains only 11 entries for this manga, and the site currently contains mixed-language chapters and some mismatched covers. The extension cannot manufacture missing or corrected website data.

## Follow-up LuotTruyen session tests

After the user unlocked the device and reserved Mihon again, LuotTruyen 1.4.5 was tested with the user's existing authenticated WebView session. The source listing visibly renders real thumbnails, including `Đại Quản Gia Là Ma Hoàng`, `Ta Trời Sinh Đã Là Nhân Vật Phản Diện`, `Đồ Đệ Của Ta Đều Là Đại Phản Phái`, and `Vạn Cổ Chí Tôn`.

- `Đại Quản Gia Là Ma Hoàng`: 960 chapter entries. In addition to chapter 944 (30 pages) from the previous pass, chapter 941 opens with 25 pages and page 13 visibly renders Vietnamese comic content. Chapter 943 was open on the device with 30 pages at the start of the follow-up; this alone is not a certification of every image in that chapter.
- `Ta Trời Sinh Đã Là Nhân Vật Phản Diện`: 522 chapter entries, latest numbered chapter 617. Chapter 617 opens with 40 pages; page 21 renders Vietnamese comic content and page 40 renders the final comic portion and website banners. The chapter-number gaps shown by Mihon were not filled or substituted from another provider.

No extension defect was reproduced in these authenticated samples, so no LuotTruyen code change, version bump or replacement APK was needed. These device tests do not certify every manga or image; an expired website session can require login again. No account/session data was exported.

## Remaining limitations

- TruyenDex 1.4.4: replaced the failing proxy with native MangaDex API, cover CDN and at-home image URLs, and an application User-Agent. No alternate provider or fallback is used. After the final change ADB showed real covers, manga details, a Vietnamese chapter for `Tonari no Heya no Dwarf-san`, and rendered chapter images at pages 1 and 14 of 26 (including actual Vietnamese comic content). The earlier cover-only experiment was superseded by this verified implementation. Three unit tests pass; release APK signature matches the existing catalog key. This is a sampled device test, not proof that all upstream manga have Vietnamese chapters.
- FoxTruyen: both `foxtruyen.net` and the configured `foxtruyen2.com` ultimately redirect to `pagerrentablespotlight.com/2149178`. No confirmed functioning canonical replacement was found.
- OTruyen: configured API `/v1/api/danh-sach/truyen-moi` and official `/v1/api/home` return HTTP 404. No confirmed official replacement API was found.
- LuotTruyen 1.4.5: ADB verified manga details and 960 chapter entries for `Đại Quản Gia Là Ma Hoàng`. Before login the reader showed `Vui lòng đăng nhập bằng Webview để xem chương này`. After the user signed in through Mihon's WebView, chapter 944 opened with 30 pages. Device screenshots confirm page 1 (site banners and comic imagery), page 16 (actual comic imagery) and page 30 (site banners) render. Thus the login session is used correctly by the existing extension in this sample; no source fix has been demonstrated as necessary. Post-login thumbnail verification and additional chapters were interrupted when the device locked. No cookies, session tokens or account data were exported or committed.
- CuuTruyen 1.4.8: ADB verified visible thumbnails, details and 88 chapter entries for `Em Gái Tôi Biết Hết`. Chapter 85 opens with 17 pages; screenshots of pages 1, 9 and 17 show rendered images, with legible Vietnamese comic content at pages 9 and 17. Thus the desktop TLS warning does not reproduce in the Android request pipeline for this sample. No source change is needed for this finding.
- DocTruyen3Q 1.4.38: ADB verified real thumbnails, details, 708 chapter entries for `Đại Phụng Đả Canh Nhân`, and actual comic content at reader page 6 of 11 for chapter 706. The reported desktop 403 was caused by the test's incorrect Referer; no source change is required for that finding.
- TopTruyen 1.4.40: after the device was reserved for Mihon, ADB verified real thumbnails, details and 708 chapter entries for `Đại Phụng Đả Canh Nhân`. Chapter 706 opens with 11 pages. Page 1 renders, page 6 contains legible Vietnamese comic content, and page 11 renders the translation team's credit/banner supplied by the chapter. No source change is needed for this sample; desktop image requests also pass with the actual extension Referer.

The existing generic catalog checker can mistake a logo/default thumbnail for reader content. Its green status alone is not evidence of a fully working extension. This report does not certify every book, page, search filter, or source as working.

No source fallback, third-party mirror substitution, credential, or signing key is included in these changes.
