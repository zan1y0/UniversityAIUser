/**
 * 文件说明：语音交互组合函数，封装浏览器语音能力、运行状态及组件卸载清理。
 */
import { onBeforeUnmount, ref } from 'vue';
/**
 * 浏览器语音识别回调数据，包含转写文本和是否最终结果。
 */
interface RecognitionEvent {
  results: {
    [index: number]: { [index: number]: { transcript: string }; isFinal: boolean };
    length: number;
  };
  resultIndex: number;
}
/**
 * 浏览器语音识别实例的最小操作接口，统一启动、停止和取消能力。
 */
interface Recognition {
  lang: string;
  continuous: boolean;
  interimResults: boolean;
  onresult: ((event: RecognitionEvent) => void) | null;
  onerror: ((event: { error: string }) => void) | null;
  onend: (() => void) | null;
  /**
   * 开始当前语音识别或考试流程，建立所需运行状态。
   */
  start(): void;
  /**
   * 停止当前语音、播放或助手运行，并清理活动资源。
   */
  stop(): void;
  /**
   * 取消当前请求或语音识别过程，停止继续等待结果。
   */
  abort(): void;
}
/**
 * 扩展浏览器全局类型，兼容不同厂商前缀的语音识别构造器。
 */
type SpeechWindow = Window & {
  SpeechRecognition?: new () => Recognition;
  webkitSpeechRecognition?: new () => Recognition;
};
/**
 * 封装浏览器识别和朗读能力，提供启动、停止及卸载清理。
 *
 * @param onText 当前流程的 onText 输入，类型为 (text: string) => void
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function useSpeech(onText?: (text: string) => void) {
  const listening = ref(false);
  const speaking = ref(false);
  const error = ref('');
  let recognition: Recognition | undefined;
  const ctor =
    (window as SpeechWindow).SpeechRecognition || (window as SpeechWindow).webkitSpeechRecognition;
  /**
   * 停止当前语音、播放或助手运行，并清理活动资源。
   */
  function stop() {
    recognition?.abort();
    listening.value = false;
    if ('speechSynthesis' in window) window.speechSynthesis.cancel();
    speaking.value = false;
  }
  /**
   * 启动语音识别并将转写文本交给页面，处理不支持或权限拒绝。
   *
   * @param lang 当前流程的 lang 输入
   */
  function listen(lang = 'zh-CN') {
    error.value = '';
    if (listening.value) {
      stop();
      return;
    }
    if (!ctor) {
      error.value = '当前浏览器不支持语音识别，请使用文字输入。';
      return;
    }
    recognition = new ctor();
    recognition.lang = lang;
    recognition.continuous = false;
    recognition.interimResults = false;
    recognition.onresult = (e) => {
      for (let i = e.resultIndex; i < e.results.length; i++)
        if (e.results[i]?.isFinal) onText?.(e.results[i]?.[0]?.transcript || '');
    };
    recognition.onerror = (e) => {
      error.value =
        e.error === 'not-allowed'
          ? '麦克风权限被拒绝，请检查浏览器设置。'
          : '语音识别失败，请使用文字输入。';
      listening.value = false;
    };
    recognition.onend = () => (listening.value = false);
    try {
      recognition.start();
      listening.value = true;
    } catch {
      error.value = '麦克风无法启动，请重试。';
    }
  }
  /**
   * 使用浏览器语音合成朗读文本，维护播放状态。
   *
   * @param text 待展示、解析、发送或朗读的文本
   * @param lang 当前流程的 lang 输入
   */
  function speak(text: string, lang = 'zh-CN') {
    error.value = '';
    if (!('speechSynthesis' in window)) {
      error.value = '当前浏览器不支持语音播放。';
      return;
    }
    window.speechSynthesis.cancel();
    const utterance = new SpeechSynthesisUtterance(text);
    utterance.lang = lang;
    utterance.onend = () => (speaking.value = false);
    utterance.onerror = () => {
      speaking.value = false;
      error.value = '语音播放失败，请阅读文字。';
    };
    speaking.value = true;
    window.speechSynthesis.speak(utterance);
  }
  onBeforeUnmount(stop);
  return { listening, speaking, error, listen, speak, stop, supported: Boolean(ctor) };
}
