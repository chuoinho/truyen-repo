# Vietnamese source verification — 2026-12-01

Device: ADB `5ce81264`, OPPO CPH2173 (Find X3 Pro), Mihon 0.20.1 installed for testing.

## Release candidates

- ZetTruyen 1.4.15: updated canonical host from `www.zettruyen4.com` to `www.zettruyen6.com`. Verified source list, visible thumbnails, details, 321 chapters for `Trở Về Làm Đại Lão Thời Mạt Thế`, and reader opening a 61-page chapter on the device. Reader page 1 includes site banners; this alone does not establish all 61 pages are correct. No cross-source requests were added.
- HamTruyen 1.4.8: migrated obsolete `/top/views`, `/top/new` and old proxy handling to the current site's `/vi`, `/vi/comic/{slug}`, and `/api/proxy-image` contract. Popular/latest/search/pagination use that site's own HTML. ADB verified visible covers, details and 11 chapters for `Tòa Tháp Của Chúa`, and reader opening chapter 648 with 135 pages and a rendered image. The site's embedded chapter data itself contains only 11 entries for this manga, and the site currently contains mixed-language chapters and some mismatched covers. The extension cannot manufacture missing or corrected website data.

## Not repaired / not certified

- TruyenDex 1.4.4: replaced the failing proxy with native MangaDex API, cover CDN and at-home image URLs, and an application User-Agent. No alternate provider or fallback is used. After the final change ADB showed real covers, manga details, a Vietnamese chapter for `Tonari no Heya no Dwarf-san`, and rendered chapter images at pages 1 and 14 of 26 (including actual Vietnamese comic content). The earlier cover-only experiment was superseded by this verified implementation. Three unit tests pass; release APK signature matches the existing catalog key. This is a sampled device test, not proof that all upstream manga have Vietnamese chapters.
- FoxTruyen: both `foxtruyen.net` and the configured `foxtruyen2.com` ultimately redirect to `pagerrentablespotlight.com/2149178`. No confirmed functioning canonical replacement was found.
- OTruyen: configured API `/v1/api/danh-sach/truyen-moi` and official `/v1/api/home` return HTTP 404. No confirmed official replacement API was found.
- LuotTruyen: sampled reader redirects to `/Account/Login?ReturnUrl=...`; its HTML has zero reader images. Requires a valid website session; no account was supplied or used.
- CuuTruyen: desktop TLS verification remains inconclusive. Not verified end-to-end on this device in this pass.
- DocTruyen3Q 1.4.38: ADB verified real thumbnails, details, 708 chapter entries for `Đại Phụng Đả Canh Nhân`, and actual comic content at reader page 6 of 11 for chapter 706. The reported desktop 403 was caused by the test's incorrect Referer; no source change is required for that finding.
- TopTruyen 1.4.40: ADB verified real thumbnails, details and 708 chapter entries for the same sample title. Desktop image requests pass with the actual extension Referer. Device reader verification is still pending because another application repeatedly took foreground during testing.

The existing generic catalog checker can mistake a logo/default thumbnail for reader content. Its green status alone is not evidence of a fully working extension. This report does not certify every book, page, search filter, or source as working.

No source fallback, third-party mirror substitution, credential, or signing key is included in these changes.
