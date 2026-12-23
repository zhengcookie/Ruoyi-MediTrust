import { afterEach, describe, expect, it, vi } from "vitest";
import { createApp, defineComponent, h, nextTick } from "vue";
import { useMediaQuery } from "../responsive";

type ChangeListener = () => void;

function mockViewport(initialMatches: boolean) {
  let matches = initialMatches;
  const listeners = new Set<ChangeListener>();
  const removeEventListener = vi.fn((_event: string, listener: ChangeListener) => listeners.delete(listener));
  const matchMedia = vi.fn(() => ({
    get matches() { return matches; },
    media: "(max-width: 720px)",
    addEventListener: vi.fn((_event: string, listener: ChangeListener) => listeners.add(listener)),
    removeEventListener,
  }) as unknown as MediaQueryList);
  vi.stubGlobal("matchMedia", matchMedia);
  return {
    change(next: boolean) {
      matches = next;
      listeners.forEach((listener) => listener());
    },
    removeEventListener,
  };
}

async function mountQuery(query = "(max-width: 720px)") {
  let result!: ReturnType<typeof useMediaQuery>;
  const host = document.createElement("div");
  document.body.appendChild(host);
  const app = createApp(defineComponent({
    setup() {
      result = useMediaQuery(query);
      return () => h("div");
    },
  }));
  app.mount(host);
  await nextTick();
  return { result, unmount: () => app.unmount() };
}

describe("useMediaQuery", () => {
  afterEach(() => {
    vi.unstubAllGlobals();
    document.body.innerHTML = "";
  });

  it("reflects initial narrow matches and reacts to viewport changes until unmounted", async () => {
    const viewport = mockViewport(true);
    const mounted = await mountQuery();
    expect(mounted.result.value).toBe(true);
    expect(viewport.removeEventListener).not.toHaveBeenCalled();
    viewport.change(false);
    await nextTick();
    expect(mounted.result.value).toBe(false);
    mounted.unmount();
    expect(viewport.removeEventListener).toHaveBeenCalledTimes(1);
  });

  it("keeps a safe desktop fallback when matchMedia is unavailable", async () => {
    vi.stubGlobal("matchMedia", undefined);
    const mounted = await mountQuery();
    expect(mounted.result.value).toBe(false);
    mounted.unmount();
  });
});
