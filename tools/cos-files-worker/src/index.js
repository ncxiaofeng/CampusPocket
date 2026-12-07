/**
 * 冻小梨（CampusPocket）COS 下载代理 Worker（files.ncxiaofeng.top）
 *
 * 作用：
 * 1. 绕过腾讯云 COS 默认域名禁止公网直接分发 .apk / .ipa 的限制（COS 侧存为 .bin，
 *    Worker 对外还原为干净的 .apk / .ipa URL 与标准 Content-Type / Content-Disposition）；
 * 2. 启用 Cloudflare 边缘缓存（24h），大幅节省 COS 回源流量；
 * 3. 白名单校验仅放行 /releases/*.apk|ipa|zip，防止被当作开放代理滥用。
 */

const ALLOWED_PATH_RE = /^\/releases\/([A-Za-z0-9._-]+\.(apk|ipa|zip))$/;

function contentTypeFor(ext) {
  switch (ext) {
    case "apk":
      return "application/vnd.android.package-archive";
    case "ipa":
      return "application/octet-stream";
    case "zip":
      return "application/zip";
    default:
      return "application/octet-stream";
  }
}

export default {
  async fetch(request, env) {
    if (request.method !== "GET" && request.method !== "HEAD") {
      return new Response("Method Not Allowed", { status: 405 });
    }

    const url = new URL(request.url);
    if (url.pathname === "/" || url.pathname === "/health") {
      return Response.redirect("https://dl.ncxiaofeng.top", 302);
    }

    const match = url.pathname.match(ALLOWED_PATH_RE);
    if (!match) {
      return new Response("Not Found", { status: 404 });
    }

    const filename = match[1];
    const ext = match[2].toLowerCase();
    const cosKey = ext === "apk" || ext === "ipa" ? `${filename}.bin` : filename;
    const upstreamUrl = `${env.COS_ORIGIN}/releases/${encodeURIComponent(cosKey)}`;

    const upstreamHeaders = new Headers();
    const range = request.headers.get("Range");
    if (range) upstreamHeaders.set("Range", range);
    const ifNoneMatch = request.headers.get("If-None-Match");
    if (ifNoneMatch) upstreamHeaders.set("If-None-Match", ifNoneMatch);
    const ifModifiedSince = request.headers.get("If-Modified-Since");
    if (ifModifiedSince) upstreamHeaders.set("If-Modified-Since", ifModifiedSince);

    const upstreamResp = await fetch(upstreamUrl, {
      method: request.method,
      headers: upstreamHeaders,
      cf: {
        cacheEverything: true,
        cacheTtlByStatus: {
          "200-299": 86400,
          "404": 60,
          "500-599": 0,
        },
      },
    });

    if (!upstreamResp.ok && upstreamResp.status !== 206 && upstreamResp.status !== 304) {
      return new Response("Upstream Not Found", { status: upstreamResp.status });
    }

    const headers = new Headers();
    headers.set("Content-Type", contentTypeFor(ext));
    headers.set("Content-Disposition", `attachment; filename="${filename}"`);
    headers.set("Cache-Control", "public, max-age=86400, s-maxage=86400");
    headers.set("X-Content-Type-Options", "nosniff");

    for (const key of ["Content-Length", "Content-Range", "Accept-Ranges", "ETag", "Last-Modified"]) {
      const val = upstreamResp.headers.get(key);
      if (val) headers.set(key, val);
    }

    return new Response(request.method === "HEAD" ? null : upstreamResp.body, {
      status: upstreamResp.status,
      headers,
    });
  },
};
