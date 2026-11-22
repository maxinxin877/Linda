// minicoze-web/src/components/plugin/pluginIcons.tsx
//
// 按插件的 code / 名称推一个语义图标。
// 后端 plugin.icon 存的是前端压缩后的 base64 图片（和个人中心头像同一套做法），
// 有值时调用方直接喂给 Avatar 的 src 即可；内置那批插件这一列是空串，
// 直接喂给 Avatar 会让每张卡片都退化成同一个方格子 —— 这里补的就是这一层。
// 自建插件的 code 和名称由用户输入，规则不能只覆盖现有这几条，所以除精确映射外还有关键词扫描。
import type { ReactNode } from 'react';
import {
  ApiOutlined,
  AppstoreOutlined,
  AudioOutlined,
  BookOutlined,
  CalculatorOutlined,
  CalendarOutlined,
  ClockCircleOutlined,
  CloudOutlined,
  CodeOutlined,
  DatabaseOutlined,
  EnvironmentOutlined,
  ExperimentOutlined,
  FileTextOutlined,
  FolderOpenOutlined,
  GlobalOutlined,
  Html5Outlined,
  LineChartOutlined,
  MailOutlined,
  PictureOutlined,
  ProfileOutlined,
  ReadOutlined,
  RobotOutlined,
  SearchOutlined,
  SettingOutlined,
  SoundOutlined,
  TableOutlined,
  TranslationOutlined,
  VideoCameraOutlined
} from '@ant-design/icons';

/** 关键词规则，命中即取，因此顺序有意义：'搜索' 必须排在 '网页' 前，否则 websearch 会被判成 HTML */
const BY_KEYWORD: Array<{ keys: string[]; icon: ReactNode }> = [
  { keys: ['time', 'clock', '时间', '时钟'], icon: <ClockCircleOutlined /> },
  { keys: ['mail', '邮件', '邮箱'], icon: <MailOutlined /> },
  { keys: ['calendar', '日程', '日历'], icon: <CalendarOutlined /> },
  { keys: ['search', '搜索', '检索'], icon: <SearchOutlined /> },
  { keys: ['trans', '翻译', '多语言'], icon: <TranslationOutlined /> },
  { keys: ['calcul', '计算'], icon: <CalculatorOutlined /> },
  { keys: ['database', 'sql', '数据库'], icon: <DatabaseOutlined /> },
  { keys: ['weather', '天气', '气象'], icon: <CloudOutlined /> },
  { keys: ['map', 'geo', '地图', '坐标', '地址'], icon: <EnvironmentOutlined /> },
  { keys: ['image', 'picture', 'photo', '图', '照片'], icon: <PictureOutlined /> },
  { keys: ['tts', 'speech', 'voice', '语音', '配音', '朗读'], icon: <SoundOutlined /> },
  { keys: ['audio', 'music', '音乐', '音频'], icon: <AudioOutlined /> },
  { keys: ['video', '视频'], icon: <VideoCameraOutlined /> },
  { keys: ['chart', 'stock', 'financ', '图表', '股票', '金融', '分析'], icon: <LineChartOutlined /> },
  { keys: ['knowledge', 'wiki', 'rag', '知识库'], icon: <BookOutlined /> },
  { keys: ['table', 'excel', 'csv', '表格'], icon: <TableOutlined /> },
  { keys: ['code', 'python', 'script', '代码'], icon: <CodeOutlined /> },
  { keys: ['http', 'api', 'rest', '接口'], icon: <ApiOutlined /> },
  { keys: ['html', 'web', 'crawl', '网页', '爬虫'], icon: <Html5Outlined /> },
  { keys: ['llm', 'gpt', 'agent', 'robot', '智能', '机器人', '大模型'], icon: <RobotOutlined /> },
  { keys: ['news', 'paper', '文章', '新闻', '资讯'], icon: <ReadOutlined /> },
  { keys: ['text', 'doc', '文档', '文本'], icon: <FileTextOutlined /> },
  { keys: ['file', 'folder', '文件', '目录'], icon: <FolderOpenOutlined /> },
  { keys: ['user', 'profile', '用户', '个人'], icon: <ProfileOutlined /> },
  { keys: ['system', 'setting', '系统', '设置'], icon: <SettingOutlined /> },
  { keys: ['test', '实验'], icon: <ExperimentOutlined /> }
];

/**
 * code 精确映射。优先级高于关键词扫描：
 * 'system' 走关键词只会落到兜底（规则里 'system' 排在最后），这里点名能让内置那批插件的图标稳定。
 */
const BY_CODE: Record<string, ReactNode> = {
  system: <SettingOutlined />,
  text_toolbox: <FileTextOutlined />,
  database: <DatabaseOutlined />,
  translate: <TranslationOutlined />,
  image: <PictureOutlined />,
  websearch: <GlobalOutlined />,
  search: <GlobalOutlined />,
  calculator: <CalculatorOutlined />,
  weather: <CloudOutlined />,
  map: <EnvironmentOutlined />,
  tts: <SoundOutlined />
};

export interface PluginIconSource {
  code?: string | null;
  name?: string | null;
}

function matchKeyword(text: string): ReactNode | undefined {
  const lower = text.toLowerCase();
  return BY_KEYWORD.find(({ keys }) => keys.some((key) => lower.includes(key)))?.icon;
}

/**
 * 取图标。调用方仍要把 `icon` URL 传给 Avatar 的 src —— src 有值时 antd 会忽略 icon，
 * 所以后端哪天真的下发图标地址，URL 优先，这里只负责「没有地址时画什么」。
 */
export function pluginIcon(plugin: PluginIconSource): ReactNode {
  const exact = plugin.code ? BY_CODE[plugin.code.toLowerCase()] : undefined;
  if (exact) return exact;

  const byCode = plugin.code ? matchKeyword(plugin.code) : undefined;
  if (byCode) return byCode;

  const byName = plugin.name ? matchKeyword(plugin.name) : undefined;
  return byName ?? <AppstoreOutlined />;
}
