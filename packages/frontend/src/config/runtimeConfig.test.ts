import { describe, expect, it } from 'vitest';
import { buildApiUrl, buildWsUrl, normalizeServerUrl, resolveServerUrl } from './runtimeConfig';

/**
 * 打包产物要能指向任意服务器：配置里填了 serverUrl 就用它，没填就同源。
 * 服务器地址由用户手输，格式五花八门（带/不带协议、带尾斜杠），
 * 必须先归一化再拼 API / WS 路径，否则会出现 //api、wss 拼错等问题。
 */
describe('normalizeServerUrl', () => {
  it('去掉尾部斜杠', () => {
    expect(normalizeServerUrl('https://chat.example.com/')).toBe('https://chat.example.com');
    expect(normalizeServerUrl('https://chat.example.com///')).toBe('https://chat.example.com');
  });

  it('没有协议时补 https', () => {
    expect(normalizeServerUrl('chat.example.com')).toBe('https://chat.example.com');
  });

  it('保留显式写的 http 协议', () => {
    expect(normalizeServerUrl('http://192.168.1.9:8080')).toBe('http://192.168.1.9:8080');
  });

  it('空白输入归一化为无效（空串）', () => {
    expect(normalizeServerUrl('   ')).toBe('');
    expect(normalizeServerUrl('')).toBe('');
  });
});

/** 配置里没填 serverUrl 时，Web 端走同源（空前缀），桌面/手机端则必须让用户选。 */
describe('resolveServerUrl', () => {
  it('配置里填了地址就用归一化后的地址', () => {
    expect(resolveServerUrl('https://chat.example.com/', '')).toBe('https://chat.example.com');
  });

  it('配置为空时用本地已保存的地址', () => {
    expect(resolveServerUrl('', 'http://10.0.0.5:8080')).toBe('http://10.0.0.5:8080');
  });

  it('配置优先于本地已保存的地址', () => {
    expect(resolveServerUrl('https://prod.example.com', 'http://old:8080')).toBe('https://prod.example.com');
  });

  it('两者都为空时返回空串（触发选择服务器页）', () => {
    expect(resolveServerUrl('', '')).toBe('');
  });
});

describe('buildApiUrl', () => {
  it('同源时空前缀直接返回路径', () => {
    expect(buildApiUrl('', '/api/auth/login')).toBe('/api/auth/login');
  });

  it('有服务器地址时拼成绝对 URL，不出现双斜杠', () => {
    expect(buildApiUrl('https://chat.example.com', '/api/groups')).toBe('https://chat.example.com/api/groups');
  });

  it('路径没带前导斜杠时自动补上', () => {
    expect(buildApiUrl('https://chat.example.com', 'api/groups')).toBe('https://chat.example.com/api/groups');
  });
});

describe('buildWsUrl', () => {
  it('同源时按 location 协议生成 ws/wss', () => {
    expect(buildWsUrl('', '/ws/chat', 'https:', 'chat.example.com')).toBe('wss://chat.example.com/ws/chat');
    expect(buildWsUrl('', '/ws/chat', 'http:', 'localhost:3000')).toBe('ws://localhost:3000/ws/chat');
  });

  it('配置了服务器地址时按该地址的协议生成 ws/wss', () => {
    expect(buildWsUrl('https://chat.example.com', '/ws/chat', 'http:', 'localhost:3000')).toBe(
      'wss://chat.example.com/ws/chat',
    );
    expect(buildWsUrl('http://10.0.0.5:8080', '/ws/chat', 'https:', 'x')).toBe('ws://10.0.0.5:8080/ws/chat');
  });

  it('服务器地址带尾斜杠时不出现双斜杠', () => {
    expect(buildWsUrl('https://chat.example.com/', '/ws/chat', 'http:', 'x')).toBe('wss://chat.example.com/ws/chat');
  });
});
