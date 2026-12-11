// 文件说明：首页分屏的类型与视图映射。首页只有两屏：第一屏「我的学习」是概览页面，第二屏「学习与提升」只放模块标签，点标签直接进入各模块的独立页面。
import type { Component } from 'vue';

/** 学习与提升屏里的一个模块入口：只做跳转，不在此屏展开模块内容。 */
export interface HubItem {
  path: string;
  short: string;
  title: string;
  subtitle: string;
  icon: string;
}

/** 学习与提升屏的分组标签（学习 / 提升）。 */
export interface HubGroup {
  label: string;
  items: HubItem[];
}

/** 首页分屏区块：概览屏渲染页面组件，学习与提升屏渲染模块标签导航。 */
export interface DeckSection {
  id: string;
  path: string;
  title: string;
  subtitle: string;
  short: string;
  icon: string;
  group: string;
  comp?: Component;
  hubGroups?: HubGroup[];
}
