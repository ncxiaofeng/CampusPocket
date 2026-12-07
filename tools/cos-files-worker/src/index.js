/**
 * 冻小梨（CampusPocket）高速下载代理 Worker（files.ncxiaofeng.top）
 *
 * 作用：
 * 1. 对外提供干净稳定的直链：
 *    - /releases/CampusPocket-<ver>.apk
 *    - /releases/CampusPocket-iOS-<ver>-unsigned.ipa
 * 2. 按文件名白名单自动映射并流式回源 GitHub Releases，彻底规避腾讯云 COS
 *    默认域名对 APK/IPA 内容的 403 DownloadForbidden 限制；
 * 3. 开启 Cloudflare 24 小时边缘缓存（支持 Range 断点续传），国内免翻墙高速直下且零流量费。
 */

const APK_RE = /^\/releases\/(CampusPocket-(\d+\.\d+\.\d+(?:[-+][A-Za-z0-9.]+)?)\.apk)$/;
const IPA_RE = /^\/releases\/(CampusPocket-iOS-(\d+\.\d+\.\d+(?:[-+][A-Za-z0-9.]+)?)-unsigned\.ipa)$/;

function resolveGithubAsset(pathname) {
  let m = pathname.match(APK_RE);
  if (m) {
    const filename = m[1];
    const ver = m[2];
    return {
      filename,
      contentType: "application/vnd.android.package-archive",
      url: `https://github.com/ncxiaofeng/CampusPocket/releases/download/v${ver}/${encodeURIComponent(filename)}`,
    };
  }
  m = pathname.match(IPA_RE);
  if (m) {
    const filename = m[1];
    const ver = m[2];
    return {
      filename,
      contentType: "application/octet-stream",
      url: `https://github.com/ncxiaofeng/CampusPocket/releases/download/ios-v${ver}/${encodeURIComponent(filename)}`,
    };
  }
  return null;
}

export default {
  async fetch(request) {
    if (request.method !== "GET" && request.method !== "HEAD") {
      return new Response("Method Not Allowed", { status: 405 });
    }

    const url = new URL(request.url);
    if (url.pathname === "/" || url.pathname === "/health") {
      return Response.redirect("https://dl.ncxiaofeng.top", 302);
    }

    const asset = resolveGithubAsset(url.pathname);
    if (!asset) {
      return new Response("Not Found", { status: 404 });
    }

    const upstreamHeaders = new Headers({
      "User-Agent": "CampusPocket-Files-Worker/1.0",
    });
    const range = request.headers.get("Range");
    if (range) upstreamHeaders.set("Range", range);
    const ifNoneMatch = request.headers.get("If-None-Match");
    if (ifNoneMatch) upstreamHeaders.set("If-None-Match", ifNoneMatch);

    const upstreamResp = await fetch(asset.url, {
      method: request.method,
      headers: upstreamHeaders,
      redirect: "follow",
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
      return new Response(`Upstream Error (${upstreamResp.status})`, {
        status: upstreamResp.status,
      });
    }

    const headers = new Headers();
    headers.set("Content-Type", asset.contentType);
    headers.set("Content-Disposition", `attachment; filename="${asset.filename}"`);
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
