/**
 * 消息搜索的纯逻辑：高亮关键词。
 *
 * 抽成纯函数便于单测——高亮是正则替换，用户输入若含正则元字符而不转义，
 * 轻则高亮错乱，重则 catastrophic backtracking。这里统一走「转义 → 包裹」。
 */

/** 转义正则元字符，让用户输入按字面匹配。 */
export function escapeRegExp(raw: string): string {
  return raw.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

export interface HighlightSegment {
  text: string;
  hit: boolean;
}

/**
 * 把文本按关键词切成「命中 / 未命中」片段，供渲染 <mark> 高亮。
 * 大小写不敏感；关键词为空时原样返回单段。
 */
export function highlightSegments(text: string, keyword: string): HighlightSegment[] {
  if (!keyword.trim()) return [{ text, hit: false }];
  const re = new RegExp(`(${escapeRegExp(keyword.trim())})`, 'gi');
  const needle = keyword.trim().toLowerCase();
  const parts = text.split(re);
  return parts.filter((p) => p.length > 0).map((p) => ({ text: p, hit: p.toLowerCase() === needle }));
}

/** 搜索结果里展示的消息内容摘要：图片/文件/撤回消息用占位文案，避免展示原始 base64/JSON。 */
export function previewContent(content: string | null | undefined, recalled?: boolean): string {
  if (recalled) return '[消息已撤回]';
  if (!content) return '';
  if (content.startsWith('data:image/')) return '[图片]';
  if (content.trim().startsWith('{')) {
    try {
      const obj = JSON.parse(content) as { kind?: string; name?: string };
      if (obj.kind === 'file') return `[文件] ${obj.name ?? ''}`.trim();
    } catch {
      /* 非 JSON，按普通文本 */
    }
  }
  return content;
}
