// SPA 兜底：任意未匹配路径返回 index.html（history 路由；Cloudflare Pages）
export async function onRequest(context) {
  const { request, env, next } = context;
  const response = await next();
  if (response.status === 404) {
    return context.env.ASSETS.fetch(new URL('/index.html', request.url));
  }
  return response;
}
