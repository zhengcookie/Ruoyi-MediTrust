import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, nextTick, type App, type Component } from 'vue';
import ElementPlus from 'element-plus';
import GuidelineQuestion from './Doctor/GuidelineQuestion.vue';
import GuidelineManagement from './Admin/GuidelineManagement.vue';
import { askGuideline, disableGuideline, importGuideline, listGuidelines } from '@/api/guideline';

vi.mock('@/api/guideline', () => ({
  askGuideline: vi.fn(), disableGuideline: vi.fn(), importGuideline: vi.fn(), listGuidelines: vi.fn(),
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

describe('guideline management', () => {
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
});
