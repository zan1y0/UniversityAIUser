import { defineStore } from 'pinia';
import { ref } from 'vue';
import { globalSearchApi, type BizType, type SearchItem } from '../api/global-search';
import { ApiError } from '../api/client';

export const useGlobalSearchStore = defineStore('global-search', () => {
  const items = ref<SearchItem[]>([]),
    total = ref(0),
    nextCursor = ref<string | null>(null);
  const hasMore = ref(false),
    busy = ref(false),
    error = ref(''),
    signature = ref(''),
    ready = ref(false),
    scrollTop = ref(0);
  let controller: AbortController | undefined,
    sequence = 0;
  let lastKeyword = '',
    lastTypes: BizType[] = [],
    owner = '';
  function cancel() {
    sequence++;
    controller?.abort();
    controller = undefined;
    busy.value = false;
  }
  function ensureOwner(user: string) {
    if (owner === user) return;
    cancel();
    owner = user;
    signature.value = '';
    items.value = [];
    total.value = 0;
    nextCursor.value = null;
    hasMore.value = false;
    ready.value = false;
    error.value = '';
    scrollTop.value = 0;
  }
/*- 搜索全部：types 传空数组。
  - 搜索专业：types 传 ["MAJOR"]。
  - 第一次搜索：游标传 null。
  - 加载更多：传上一批返回的 nextCursor。
  - signal 用于取消旧请求，避免旧结果覆盖新结果
  */
  async function load(keyword: string, type: BizType | 'ALL', more = false, force = false) {
    const key = `${owner}:${keyword}:${type}`;
    if (!force && !more && ready.value && signature.value === key) return;
    if (more && (!hasMore.value || !nextCursor.value || busy.value)) return;
    if (!more && nextCursor.value && (signature.value !== key || force))
      void globalSearchApi.close(lastKeyword, lastTypes, nextCursor.value).catch(() => {});
    cancel();
    const current = sequence;
    controller = new AbortController();
    busy.value = true;
    error.value = '';
    if (!more) {
      signature.value = key;
      items.value = [];
      total.value = 0;
      nextCursor.value = null;
      hasMore.value = false;
      ready.value = false;
      scrollTop.value = 0;
    }
    lastKeyword = keyword;
    lastTypes = type === 'ALL' ? [] : [type];
    try {
      const page = await globalSearchApi.search(
        keyword,
        lastTypes,
        more ? nextCursor.value : null,
        controller.signal,
      );
      if (current !== sequence) return;
      items.value = more ? items.value.concat(page.items) : page.items;
      total.value = page.total;
      hasMore.value = page.hasMore;
      nextCursor.value = page.nextCursor;
      ready.value = true;
    } catch (failure) {
      if (current === sequence)
        error.value = failure instanceof ApiError ? failure.message : '搜索失败，请稍后重试';
    } finally {
      if (current === sequence) busy.value = false;
    }
  }
  return {
    items,
    total,
    nextCursor,
    hasMore,
    busy,
    error,
    signature,
    ready,
    scrollTop,
    cancel,
    ensureOwner,
    load,
  };
});
