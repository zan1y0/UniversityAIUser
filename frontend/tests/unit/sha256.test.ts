import { describe, expect, it } from 'vitest';
import { Sha256 } from '../../src/api/sha256';

const encoder = new TextEncoder();

describe('增量 SHA-256', () => {
  it('空内容与标准测试向量一致', () => {
    expect(new Sha256().hex()).toBe('e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855');
    expect(new Sha256().update(encoder.encode('abc')).hex()).toBe(
      'ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad',
    );
  });

  it('分多次更新与一次更新结果一致', () => {
    const data = encoder.encode('a'.repeat(1000) + '中文增量摘要');
    const oneShot = new Sha256().update(data).hex();
    const split = new Sha256();
    for (let offset = 0; offset < data.length; offset += 7) split.update(data.subarray(offset, offset + 7));
    expect(split.hex()).toBe(oneShot);
  });
});