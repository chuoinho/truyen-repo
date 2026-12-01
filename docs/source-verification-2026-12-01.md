# Vietnamese source verification — 2026-12-01

Device: ADB `5ce81264`, OPPO CPH2173 (Find X3 Pro), Mihon 0.20.1 installed for testing.

## Release candidates

- ZetTruyen 1.4.15: updated canonical host from `www.zettruyen4.com` to `www.zettruyen6.com`. Verified source list, visible thumbnails, details, 321 chapters for `Trở Về Làm Đại Lão Thời Mạt Thế`, and reader opening a 61-page chapter on the device. Reader page 1 includes site banners; this alone does not establish all 61 pages are correct. No cross-source requests were added.
- HamTruyen 1.4.8: migrated obsolete `/top/views`, `/top/new` and old proxy handling to the current site's `/vi`, `/vi/comic/{slug}`, and `/api/proxy-image` contract. Popular/latest/search/pagination use that site's own HTML. ADB verified visible covers, details and 11 chapters for `Tòa Tháp Của Chúa`, and reader opening chapter 648 with 135 pages and a rendered image. The site's embedded chapter data itself contains only 11 entries for this manga, and the site currently contains mixed-language chapters and some mismatched covers. The extension cannot manufacture missing or corrected website data.

## Not repaired / not certified

- TruyenDex: API lists and Vietnamese chapter lists work intermittently through its official proxy; ADB showed 11 chapters for `Nami no Shijima no Horizont`, but opening the reader returned HTTP 502. The cover proxy returns HTTP 400 for sampled covers. Direct `uploads.mangadex.org` cover requests worked on the desktop but thumbnails remained blank on the device. The experimental 1.4.4 change was reverted in source and is not published.
- FoxTruyen: both `foxtruyen.net` and the configured `foxtruyen2.com` ultimately redirect to `pagerrentablespotlight.com/2149178`. No confirmed functioning canonical replacement was found.
- OTruyen: configured API `/v1/api/danh-sach/truyen-moi` and official `/v1/api/home` return HTTP 404. No confirmed official replacement API was found.
- LuotTruyen: sampled reader redirects to `/Account/Login?ReturnUrl=...`; its HTML has zero reader images. Requires a valid website session; no account was supplied or used.
- CuuTruyen: desktop TLS verification remains inconclusive. Not verified end-to-end on this device in this pass.
- DocTruyen3Q and TopTruyen: the reported desktop 403 was caused by testing with the wrong Referer. The same WebP URL returns HTTP 200 with the actual extension's Referer. No source change was justified by that failure. Not certified end-to-end on this device in this pass.

The existing generic catalog checker can mistake a logo/default thumbnail for reader content. Its green status alone is not evidence of a fully working extension. This report does not certify every book, page, search filter, or source as working.

No source fallback, third-party mirror substitution, credential, or signing key is included in these changes.
