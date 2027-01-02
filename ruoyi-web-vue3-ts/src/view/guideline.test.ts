import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, nextTick, type App, type Component } from 'vue';
import ElementPlus from 'element-plus';
import GuidelineQuestion from './Doctor/GuidelineQuestion.vue';
import GuidelineManagement from './Admin/GuidelineManagement.vue';
import { askGuideline, askPresetGuideline, disableGuideline, enableGuideline, importGuideline, listGuidelines } from '@/api/guideline';

vi.mock('@/api/guideline', () => ({
  askGuideline: vi.fn(), askPresetGuideline: vi.fn(), disableGuideline: vi.fn(), enableGuideline: vi.fn(), importGuideline: vi.fn(), listGuidelines: vi.fn(),
}));

let app: App;
let host: HTMLDivElement;
const settle = async () => { await new Promise(resolve => setTimeout(resolve, 0)); await nextTick(); };
function mount(component: Component) {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp(component);
  app.use(ElementPlus);
  app.mount(host);
}
function input(element: HTMLInputElement | HTMLTextAreaElement, value: string) {
  element.value = value;
  element.dispatchEvent(new Event('input', { bubbles: true }));
}
async function submitQuestion() {
  input(host.querySelector('textarea')!, '  高血压  ');
  await nextTick();
  host.querySelector('form')!.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
  await settle();
}

beforeEach(() => { vi.resetAllMocks(); });
afterEach(() => { app?.unmount(); host?.remove(); document.querySelectorAll('.el-overlay, .el-message').forEach(node => node.remove()); });

describe('guideline question', () => {
  it('shows a successful answer and its citation', async () => {
    vi.mocked(askGuideline).mockResolvedValue({ data: { status: 'SUCCESS', answer: '建议测量血压', citations: [{ documentId: 'guide-1', title: '示例', version: '1', fragmentId: 'paragraph-1', exactText: '应定期测量血压', quote: '应定期测量血压' }], demo: false } } as never);
    mount(GuidelineQuestion);
    await submitQuestion();
    expect(askGuideline).toHaveBeenCalledWith('高血压', false);
    expect(host.textContent).toContain('提交的问题');
    expect(host.textContent).toContain('高血压');
    expect(host.textContent).toContain('建议测量血压');
    expect(host.textContent).toContain('guide-1');
    expect(host.textContent).toContain('paragraph-1');
    expect(host.textContent).toContain('应定期测量血压');
  });

  it('clears the old answer when the question is edited', async () => {
    vi.mocked(askGuideline).mockResolvedValue({ data: { status: 'NO_EVIDENCE' } } as never);
    mount(GuidelineQuestion);
    await submitQuestion();
    expect(host.textContent).toContain('没有匹配的启用指南');
    input(host.querySelector('textarea')!, '新问题');
    await nextTick();
    expect(host.textContent).not.toContain('没有匹配的启用指南');
    expect(host.textContent).not.toContain('提交的问题');
  });

  it('ignores a stale response and prevents duplicate submissions', async () => {
    let resolve!: (value: never) => void;
    vi.mocked(askGuideline).mockReturnValue(new Promise(r => { resolve = r; }));
    mount(GuidelineQuestion);
    await submitQuestion();
    input(host.querySelector('textarea')!, '新问题');
    await nextTick();
    host.querySelector('form')!.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
    expect(askGuideline).toHaveBeenCalledTimes(1);
    resolve({ data: { status: 'NO_EVIDENCE' } } as never);
    await settle();
    expect(host.textContent).not.toContain('没有匹配的启用指南');
    expect(host.textContent).not.toContain('提交的问题');
    vi.mocked(askGuideline).mockResolvedValue({ data: { status: 'NO_EVIDENCE' } } as never);
    host.querySelector('form')!.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
    await settle();
    expect(askGuideline).toHaveBeenLastCalledWith('新问题', false);
    expect(host.textContent).toContain('新问题');
    expect(host.textContent).toContain('没有匹配的启用指南');
  });

  it.each([
    ['NO_EVIDENCE', '没有匹配的启用指南'],
    ['MODEL_UNAVAILABLE', '模型不可用'],
    ['INVALID_CITATION', '引用校验未通过'],
  ])('does not show an answer for %s', async (status, message) => {
    vi.mocked(askGuideline).mockResolvedValue({ data: { status, answer: '不应显示的回答', citations: [{ documentId: 'x', quote: '不应显示的引用' }], demo: false } } as never);
    mount(GuidelineQuestion);
    await submitQuestion();
    expect(host.textContent).toContain(message);
    expect(host.textContent).not.toContain('不应显示的回答');
    expect(host.textContent).not.toContain('不应显示的引用');
  });

  it('shows a request failure', async () => {
    vi.mocked(askGuideline).mockRejectedValue(new Error('offline'));
    mount(GuidelineQuestion);
    await submitQuestion();
    expect(host.textContent).toContain('查询失败');
  });

  it('rejects a successful response with no citations', async () => {
    vi.mocked(askGuideline).mockResolvedValue({ data: { status: 'SUCCESS', answer: '不应显示的回答', citations: [], demo: false } } as never);
    mount(GuidelineQuestion);
    await submitQuestion();
    expect(host.textContent).toContain('回答或引用缺失');
    expect(host.textContent).not.toContain('不应显示的回答');
  });
});

describe('preset fictional guideline question', () => {
  const citation = { documentId: 'preset-blue-starflower-v1', title: '虚构蓝星花', version: 'v1', fragmentId: 'paragraph-1', exactText: '蓝星花', quote: '蓝星花' };
  const clickPreset = async () => {
    const button = Array.from(host.querySelectorAll('button')).find(item => item.textContent?.includes('运行预置案例'))!;
    expect(button).toBeTruthy();
    button.click();
    await settle();
  };

  it('runs the fixed preset case and displays answer with verified citation fields', async () => {
    vi.mocked(askPresetGuideline).mockResolvedValue({ data: { status: 'SUCCESS', answer: '蓝星花是虚构花朵。', citations: [citation], demo: false } } as never);
    mount(GuidelineQuestion);
    await clickPreset();
    expect(askPresetGuideline).toHaveBeenCalledWith('blue-starflower-basic');
    expect(host.querySelector('.preset-panel')?.textContent).toContain('蓝星花是什么？');
    expect(host.querySelector('.preset-result')?.textContent).toContain('蓝星花是虚构花朵。');
    expect(host.querySelector('.preset-result')?.textContent).toContain('preset-blue-starflower-v1');
    expect(host.querySelector('.preset-result')?.textContent).toContain('v1');
    expect(host.querySelector('.preset-result')?.textContent).toContain('paragraph-1');
  });

  it.each([
    ['OUTBOUND_DISABLED', '外发未开启'],
    ['OVERLOADED', '并发已满'],
    ['MODEL_UNAVAILABLE', '模型不可用'],
    ['INVALID_CITATION', '引用校验未通过'],
    ['NO_EVIDENCE', '预置证据已停用'],
  ])('hides answer and citations for preset status %s', async (status, expectedText) => {
    vi.mocked(askPresetGuideline).mockResolvedValue({
      data: { status, answer: '绝不应显示的模型答案', citations: [citation], demo: false },
    } as never);
    mount(GuidelineQuestion);
    await clickPreset();
    const panel = host.querySelector('.preset-result');
    expect(panel).toBeTruthy();
    expect(panel!.textContent).toContain(expectedText);
    expect(panel!.textContent).not.toContain('绝不应显示的模型答案');
    expect(panel!.textContent).not.toContain('preset-blue-starflower-v1');
  });

  it('hides malformed preset success, prevents duplicate in-flight calls, and recovers after failure', async () => {
    vi.mocked(askPresetGuideline).mockResolvedValueOnce({
      data: { status: 'SUCCESS', answer: '残缺引用答案', citations: [{ ...citation, version: '' }], demo: false },
    } as never);
    mount(GuidelineQuestion);
    await clickPreset();
    expect(host.querySelector('.preset-result')?.textContent).toContain('回答或引用缺失');
    expect(host.querySelector('.preset-result')?.textContent).not.toContain('残缺引用答案');

    vi.mocked(askPresetGuideline).mockRejectedValueOnce(Object.assign(new Error('forbidden'), { status: 403 }));
    const button = Array.from(host.querySelectorAll('button')).find(item => item.textContent?.includes('运行预置案例'))!;
    button.click();
    await settle();
    expect(host.querySelector('.preset-result')?.textContent).toContain('预置查询失败');
    expect(host.querySelector('.preset-result')?.textContent).not.toContain('蓝星花是虚构花朵');

    let resolveSlow!: (value: never) => void;
    vi.mocked(askPresetGuideline).mockReturnValueOnce(new Promise(r => { resolveSlow = r; }));
    button.click();
    await nextTick();
    button.click();
    await nextTick();
    expect(askPresetGuideline).toHaveBeenCalledTimes(3);
    resolveSlow({ data: { status: 'SUCCESS', answer: '恢复后的答案', citations: [citation], demo: false } } as never);
    await settle();
    expect(host.querySelector('.preset-result')?.textContent ?? '').toContain('恢复后的答案');
  });
});

describe('guideline management', () => {
  it('enables a disabled version after confirmation', async () => {
    const document = { id: 'g1', title: '虚构指南', source: '示例', version: 'v1', content: '虚构原文', enabled: false };
    vi.mocked(listGuidelines).mockResolvedValueOnce({ data: [document] } as never).mockResolvedValue({ data: [{ ...document, enabled: true }] } as never);
    vi.mocked(enableGuideline).mockResolvedValue({} as never);
    mount(GuidelineManagement);
    await settle();
    Array.from(host.querySelectorAll('button')).find(item => item.textContent?.trim() === '启用')!.click();
    await settle();
    window.document.querySelector<HTMLButtonElement>('.el-message-box .el-button--primary')!.click();
    await settle();
    expect(enableGuideline).toHaveBeenCalledWith('g1');
    expect(listGuidelines).toHaveBeenCalledTimes(2);
    expect(Array.from(host.querySelectorAll('button')).some(item => item.textContent?.trim() === '停用')).toBe(true);
  });
  it('locks the import form until the request completes', async () => {
    let resolve!: (value: never) => void;
    vi.mocked(listGuidelines).mockResolvedValue({ data: [] } as never);
    vi.mocked(importGuideline).mockReturnValue(new Promise(r => { resolve = r; }));
    mount(GuidelineManagement);
    await settle();
    const fields = host.querySelectorAll<HTMLInputElement | HTMLTextAreaElement>('form input, form textarea');
    ['新指南', '来源', '2025', '指南原文'].forEach((value, index) => input(fields[index], value));
    await nextTick();
    const form = host.querySelector('form')!;
    form.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
    await nextTick();
    expect(Array.from(fields).every(field => field.disabled)).toBe(true);
    form.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
    expect(importGuideline).toHaveBeenCalledTimes(1);
    resolve({ data: {} } as never);
    await settle();
    expect(Array.from(fields).every(field => !field.disabled)).toBe(true);
    expect(fields[0].value).toBe('');
  });

  it('imports a guideline and refreshes the displayed list', async () => {
    const document = { id: 'g1', title: '新指南', source: '来源', version: '2025', content: '指南原文', enabled: true };
    vi.mocked(listGuidelines).mockResolvedValueOnce({ data: [] } as never).mockResolvedValue({ data: [document] } as never);
    vi.mocked(importGuideline).mockResolvedValue({ data: document } as never);
    mount(GuidelineManagement);
    await settle();
    const fields = host.querySelectorAll<HTMLInputElement | HTMLTextAreaElement>('form input, form textarea');
    ['新指南', '来源', '2025', '指南原文'].forEach((value, index) => input(fields[index], value));
    await nextTick();
    host.querySelector('form')!.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
    await settle();
    expect(importGuideline).toHaveBeenCalledWith({ title: '新指南', source: '来源', version: '2025', content: '指南原文' });
    expect(host.textContent).toContain('新指南');
    expect(fields[0].value).toBe('');
  });

  it('disables a guideline after confirmation', async () => {
    const document = { id: 'g1', title: '现有指南', source: '来源', version: '2025', content: '原文', enabled: true };
    vi.mocked(listGuidelines).mockResolvedValueOnce({ data: [document] } as never).mockResolvedValue({ data: [{ ...document, enabled: false }] } as never);
    vi.mocked(disableGuideline).mockResolvedValue({} as never);
    mount(GuidelineManagement);
    await settle();
    const button = Array.from(host.querySelectorAll('button')).find(item => item.textContent?.includes('停用'))!;
    button.click();
    await settle();
    const confirm = window.document.querySelector<HTMLButtonElement>('.el-message-box .el-button--primary');
    expect(confirm).toBeTruthy();
    confirm!.click();
    await settle();
    expect(disableGuideline).toHaveBeenCalledWith('g1');
    expect(host.textContent).toContain('已停用');
  });

  it('shows backend rejection reason and keeps form input when import fails', async () => {
    vi.mocked(listGuidelines).mockResolvedValue({ data: [] } as never);
    vi.mocked(importGuideline).mockRejectedValue(new Error('Guideline version already exists'));
    mount(GuidelineManagement);
    await settle();
    const fields = host.querySelectorAll<HTMLInputElement | HTMLTextAreaElement>('form input, form textarea');
    ['虚构重复指南', '虚构来源', 'v1', '重复原文'].forEach((value, index) => input(fields[index], value));
    await nextTick();
    host.querySelector('form')!.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
    await settle();
    const toasts = Array.from(document.querySelectorAll('.el-message')).map(node => node.textContent ?? '').join(' ');
    expect(toasts).toContain('Guideline version already exists');
    expect(listGuidelines).toHaveBeenCalledTimes(1);
    expect(fields[0].value).toBe('虚构重复指南');
    expect(fields[2].value).toBe('v1');
    expect(Array.from(fields).every(field => !field.disabled)).toBe(true);
  });

  it('shows reason and reloads list when enable or disable fails on the server', async () => {
    const documentState = { id: 'g1', title: '虚构指南', source: '示例', version: 'v1', content: '虚构原文', enabled: false };
    vi.mocked(listGuidelines).mockResolvedValue({ data: [documentState] } as never);
    vi.mocked(enableGuideline).mockRejectedValue(new Error('Guideline not found'));
    mount(GuidelineManagement);
    await settle();
    Array.from(host.querySelectorAll('button')).find(item => item.textContent?.trim() === '启用')!.click();
    await settle();
    window.document.querySelector<HTMLButtonElement>('.el-message-box .el-button--primary')!.click();
    await settle();
    expect(enableGuideline).toHaveBeenCalledWith('g1');
    const toasts = Array.from(document.querySelectorAll('.el-message')).map(node => node.textContent ?? '').join(' ');
    expect(toasts).toContain('Guideline not found');
    expect(listGuidelines).toHaveBeenCalledTimes(2);
  });
});
