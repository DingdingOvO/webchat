import { describe, expect, it } from 'vitest';
import { escapeRegExp, highlightSegments, previewContent } from './messageSearch';

describe('escapeRegExp', () => {
  it('转义正则元字符，让输入按字面匹配', () => {
    expect(escapeRegExp('.*')).toBe('\\.\\*');
    expect(escapeRegExp('a+b?')).toBe('a\\+b\\?');
    expect(escapeRegExp('普通文字')).toBe('普通文字');
  });
});

describe('highlightSegments', () => {
  it('大小写不敏感地切出命中片段', () => {
    const segs = highlightSegments('明天开会讨论 OPEN 方案', '开会');
    expect(segs).toEqual([
      { text: '明天', hit: false },
      { text: '开会', hit: true },
      { text: '讨论 OPEN 方案', hit: false },
    ]);
  });

  it('命中多处', () => {
    const segs = highlightSegments('go go go', 'go');
    expect(segs.filter((s) => s.hit)).toHaveLength(3);
  });

  it('关键词含正则元字符时按字面高亮，不报错', () => {
    const segs = highlightSegments('a.c 和 abc', '.');
    expect(segs.find((s) => s.hit)?.text).toBe('.');
  });

  it('空关键词原样返回单段', () => {
    expect(highlightSegments('hello', '')).toEqual([{ text: 'hello', hit: false }]);
  });
});

describe('previewContent', () => {
  it('撤回消息显示占位，不暴露原文', () => {
    expect(previewContent('敏感原文', true)).toBe('[消息已撤回]');
  });

  it('图片消息显示占位，不展示 base64', () => {
    expect(previewContent('data:image/png;base64,AAAA')).toBe('[图片]');
  });

  it('文件消息显示文件名', () => {
    expect(previewContent('{"kind":"file","name":"报告.pdf"}')).toBe('[文件] 报告.pdf');
  });

  it('普通文本原样返回', () => {
    expect(previewContent('明天开会')).toBe('明天开会');
  });
});
