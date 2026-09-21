const crypto = require("node:crypto");
const fs = require("node:fs/promises");
const http = require("node:http");
const path = require("node:path");

const PORT = Number(process.env.PORT || 4177);
const HOST = process.env.HOST || "127.0.0.1";
const PUBLIC_DIR = path.join(__dirname, "public");

const API_URL = "https://api.cloudkk-v1.xyz/api";
const AES_KEY = "GCERKSmf28E6nWwrnR8Lz4f7TacKpzMy7aK0rxSB";
const FALLBACK_BASE_URL = "https://minotruyenv7.xyz";
const REDIRECT_HOST = "minotruyen.pages.dev";
const USER_AGENT =
  "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/126 Safari/537.36";

const CATEGORIES = [
  { key: "manga", name: "MinoTruyen Manga" },
  { key: "comics", name: "MinoTruyen Comics" },
  { key: "hentai", name: "MinoTruyen Hentai" },
];

const MINO_BASE_URL_REGEX = /https:\/\/minotruyenv\d+\.xyz/;
const SCRIPT_SRC_REGEX = /src="([^"]+\.js)"/g;
const ENCRYPTED_DATA_REGEX = /([a-f0-9]{32}:U2FsdGVk[A-Za-z0-9+/=]+)/;

const CONTENT_TYPES = {
  ".css": "text/css; charset=utf-8",
  ".html": "text/html; charset=utf-8",
  ".js": "text/javascript; charset=utf-8",
  ".json": "application/json; charset=utf-8",
  ".svg": "image/svg+xml",
};

async function fetchText(url, options = {}) {
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), options.timeoutMs || 15000);
  const started = performance.now();

  try {
    const response = await fetch(url, {
      redirect: "follow",
      signal: controller.signal,
      headers: {
        "user-agent": USER_AGENT,
        ...(options.headers || {}),
      },
    });
    const text = await response.text();

    return {
      finalUrl: response.url,
      headers: response.headers,
      ms: Math.round(performance.now() - started),
      ok: response.ok,
      status: response.status,
      text,
    };
  } finally {
    clearTimeout(timeout);
  }
}

async function fetchJson(url, headers = {}) {
  const result = await fetchText(url, { headers });
  try {
    result.json = JSON.parse(result.text);
  } catch (error) {
    result.jsonError = error.message;
  }
  return result;
}

function step(name, ok, details = {}) {
  return {
    name,
    ok: Boolean(ok),
    ...details,
  };
}

async function resolveBaseUrl(category) {
  const redirectUrl = `https://minotruyen.pages.dev/r/${category}`;
  const response = await fetchText(redirectUrl);
  const finalUrl = new URL(response.finalUrl);

  if (finalUrl.host !== REDIRECT_HOST) {
    return {
      baseUrl: finalUrl.origin,
      response,
      via: "redirect",
    };
  }

  const directBaseUrl = response.text.match(MINO_BASE_URL_REGEX)?.[0];
  if (directBaseUrl) {
    return {
      baseUrl: directBaseUrl.replace(/\/$/, ""),
      response,
      via: "html",
    };
  }

  for (const match of response.text.matchAll(SCRIPT_SRC_REGEX)) {
    const sourcePath = match[1].replaceAll("&amp;", "&");
    if (!sourcePath.includes("/app/r/")) continue;

    const scriptUrl = new URL(sourcePath, response.finalUrl).toString();
    const script = await fetchText(scriptUrl);
    const scriptBaseUrl = script.text.match(MINO_BASE_URL_REGEX)?.[0];
    if (scriptBaseUrl) {
      return {
        baseUrl: scriptBaseUrl.replace(/\/$/, ""),
        response,
        scriptUrl,
        via: "script",
      };
    }
  }

  return {
    baseUrl: FALLBACK_BASE_URL,
    response,
    via: "fallback",
  };
}

function evpBytesToKey(password, salt, keyLength = 32, ivLength = 16) {
  let generated = Buffer.alloc(0);
  let previous = Buffer.alloc(0);

  while (generated.length < keyLength + ivLength) {
    const md5 = crypto.createHash("md5");
    md5.update(previous);
    md5.update(Buffer.from(password, "utf8"));
    md5.update(salt);
    previous = md5.digest();
    generated = Buffer.concat([generated, previous]);
  }

  return {
    iv: generated.subarray(keyLength, keyLength + ivLength),
    key: generated.subarray(0, keyLength),
  };
}

function decryptCryptoJs(cipherTextBase64, password) {
  const encrypted = Buffer.from(cipherTextBase64, "base64");
  const salt = encrypted.subarray(8, 16);
  const cipherText = encrypted.subarray(16);
  const { key, iv } = evpBytesToKey(password, salt);
  const decipher = crypto.createDecipheriv("aes-256-cbc", key, iv);

  return Buffer.concat([decipher.update(cipherText), decipher.final()]).toString("utf8");
}

function chapterNumberForUrl(chapterNumber) {
  return String(chapterNumber).replace(/\.0$/, "");
}

async function checkImage(imageUrl, baseUrl) {
  const normalizedUrl = imageUrl.startsWith("//")
    ? `https:${imageUrl}`
    : imageUrl.startsWith("/")
      ? `${baseUrl}${imageUrl}`
      : imageUrl;

  const started = performance.now();
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), 15000);

  try {
    const response = await fetch(normalizedUrl, {
      signal: controller.signal,
      headers: {
        range: "bytes=0-4095",
        "user-agent": USER_AGENT,
      },
    });
    const bytes = Buffer.from(await response.arrayBuffer()).length;

    return {
      bytes,
      contentType: response.headers.get("content-type"),
      ms: Math.round(performance.now() - started),
      ok: response.ok && bytes > 0,
      status: response.status,
      url: normalizedUrl,
    };
  } finally {
    clearTimeout(timeout);
  }
}

async function checkCategory(category) {
  const categoryInfo = CATEGORIES.find((item) => item.key === category) || {
    key: category,
    name: category,
  };
  const started = performance.now();
  const steps = [];
  const result = {
    category,
    name: categoryInfo.name,
    ok: false,
    steps,
  };

  try {
    const resolved = await resolveBaseUrl(category);
    const baseUrl = resolved.baseUrl;
    result.baseUrl = baseUrl;
    steps.push(
      step("Resolve domain", true, {
        detail: `${baseUrl} via ${resolved.via}`,
        ms: resolved.response.ms,
        status: resolved.response.status,
      }),
    );

    const apiHeaders = {
      origin: baseUrl,
      referer: `${baseUrl}/`,
    };

    const listUrl = `${API_URL}/books?take=24&page=1&category=${encodeURIComponent(category)}`;
    const list = await fetchJson(listUrl, apiHeaders);
    const books = Array.isArray(list.json?.books) ? list.json.books : [];
    steps.push(
      step("List API", list.ok && books.length > 0, {
        count: books.length,
        detail: `${books.length} books, total ${list.json?.countBook ?? "unknown"}`,
        ms: list.ms,
        status: list.status,
        url: listUrl,
      }),
    );
    if (!books.length) throw new Error("List API returned no books");

    const book = books[0];
    result.sampleBook = {
      id: book.bookId,
      title: book.title,
    };

    const detailUrl = `${baseUrl}/${category}/books/${book.bookId}`;
    const detail = await fetchText(detailUrl, {
      headers: {
        referer: `${baseUrl}/`,
      },
    });
    const detailHasBookData = detail.text.includes('"book"') || detail.text.includes("bookId");
    steps.push(
      step("Detail page", detail.ok && detailHasBookData, {
        detail: detailHasBookData ? "book data found" : "book data missing",
        ms: detail.ms,
        status: detail.status,
        url: detailUrl,
      }),
    );
    if (!detailHasBookData) throw new Error("Detail page does not include book data");

    const chaptersUrl = `${API_URL}/chapters/${book.bookId}?order=desc&take=5000`;
    const chaptersResponse = await fetchJson(chaptersUrl, apiHeaders);
    const chapters = Array.isArray(chaptersResponse.json?.chapters)
      ? chaptersResponse.json.chapters
      : [];
    steps.push(
      step("Chapter API", chaptersResponse.ok && chapters.length > 0, {
        count: chapters.length,
        detail: `${chapters.length} chapters`,
        ms: chaptersResponse.ms,
        status: chaptersResponse.status,
        url: chaptersUrl,
      }),
    );
    if (!chapters.length) throw new Error("Chapter API returned no chapters");

    const chapter = chapters[0];
    result.sampleChapter = {
      number: chapter.chapterNumber,
      title: chapter.num,
    };

    const readUrl = `${baseUrl}/${category}/books/${book.bookId}/${chapterNumberForUrl(
      chapter.chapterNumber,
    )}`;
    const read = await fetchText(readUrl, {
      headers: {
        referer: `${baseUrl}/`,
      },
    });
    const encrypted = read.text.match(ENCRYPTED_DATA_REGEX)?.[1];
    steps.push(
      step("Read page", read.ok && Boolean(encrypted), {
        detail: encrypted ? "encrypted payload found" : "encrypted payload missing",
        ms: read.ms,
        status: read.status,
        url: readUrl,
      }),
    );
    if (!encrypted) throw new Error("Read page has no encrypted chapter payload");

    const encryptedPayload = encrypted.split(":").slice(1).join(":");
    const decrypted = decryptCryptoJs(encryptedPayload, AES_KEY);
    const servers = JSON.parse(decrypted);
    const pageCount = Array.isArray(servers)
      ? servers.reduce((count, server) => count + (server.content?.length || 0), 0)
      : 0;
    const firstImage = servers?.find((server) => server.content?.length)?.content?.[0]?.imageUrl;

    steps.push(
      step("Decrypt pages", pageCount > 0, {
        count: pageCount,
        detail: `${servers.length} servers, ${pageCount} pages`,
      }),
    );
    if (!pageCount || !firstImage) throw new Error("Decrypted payload has no image pages");

    const image = await checkImage(firstImage, baseUrl);
    steps.push(
      step("Image fetch", image.ok, {
        bytes: image.bytes,
        detail: `${image.contentType || "unknown"} ${image.bytes} bytes`,
        ms: image.ms,
        status: image.status,
        url: image.url,
      }),
    );

    result.ok = steps.every((item) => item.ok);
  } catch (error) {
    result.error = error.message || String(error);
    steps.push(
      step("Result", false, {
        detail: result.error,
      }),
    );
  }

  result.ms = Math.round(performance.now() - started);
  return result;
}

async function checkAll() {
  const startedAt = new Date().toISOString();
  const categories = await Promise.all(CATEGORIES.map((item) => checkCategory(item.key)));

  return {
    checkedAt: startedAt,
    ok: categories.every((category) => category.ok),
    categories,
  };
}

function sendJson(response, statusCode, payload) {
  response.writeHead(statusCode, {
    "cache-control": "no-store",
    "content-type": "application/json; charset=utf-8",
  });
  response.end(JSON.stringify(payload, null, 2));
}

async function serveStatic(request, response) {
  const requestUrl = new URL(request.url, `http://${request.headers.host}`);
  const pathname = requestUrl.pathname === "/" ? "/index.html" : requestUrl.pathname;
  const filePath = path.normalize(path.join(PUBLIC_DIR, pathname));

  if (!filePath.startsWith(PUBLIC_DIR)) {
    response.writeHead(403);
    response.end("Forbidden");
    return;
  }

  try {
    const content = await fs.readFile(filePath);
    response.writeHead(200, {
      "content-type": CONTENT_TYPES[path.extname(filePath)] || "application/octet-stream",
    });
    response.end(content);
  } catch {
    response.writeHead(404);
    response.end("Not found");
  }
}

function createServer() {
  return http.createServer(async (request, response) => {
    try {
      const requestUrl = new URL(request.url, `http://${request.headers.host}`);

      if (requestUrl.pathname === "/api/check") {
        sendJson(response, 200, await checkAll());
        return;
      }

      if (requestUrl.pathname.startsWith("/api/check/")) {
        const category = requestUrl.pathname.split("/").pop();
        if (!CATEGORIES.some((item) => item.key === category)) {
          sendJson(response, 404, { error: `Unknown category: ${category}` });
          return;
        }
        sendJson(response, 200, await checkCategory(category));
        return;
      }

      await serveStatic(request, response);
    } catch (error) {
      sendJson(response, 500, {
        error: error.message || String(error),
      });
    }
  });
}

if (process.argv.includes("--once")) {
  checkAll()
    .then((result) => {
      process.stdout.write(`${JSON.stringify(result, null, 2)}\n`);
      process.exit(result.ok ? 0 : 1);
    })
    .catch((error) => {
      console.error(error);
      process.exit(1);
    });
} else {
  createServer().listen(PORT, HOST, () => {
    console.log(`Mino status checker: http://${HOST}:${PORT}`);
  });
}
