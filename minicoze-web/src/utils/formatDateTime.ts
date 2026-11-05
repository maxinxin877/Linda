// minicoze-web/src/utils/formatDateTime.ts

/**
 * 后端 LocalDateTime 的 ISO 串（"2026-11-03T12:34:56"，也可能带毫秒或空格分隔）
 * -> "2026-11-03 12:34"。
 *
 * 刻意不用 new Date() 解析：DDL 是 TIMESTAMP WITHOUT TIME ZONE，写入方是
 * LocalDateTime.now()，串里没有任何时区后缀。走 Date 会被按 UTC 解析再转本地时区，
 * 东八区凭空差 8 小时，而且差值随用户机器时区变化，测试时看不出来。
 * 这里只用正则切字符串，机器时区参与不进来。
 *
 * 也没引 dayjs：它只是 antd 的传递依赖，package.json 没声明，import 它属于幻影依赖，
 * antd 升大版本或依赖树一变就静默炸；而这里不需要时区换算、日期算术、相对时间。
 */
const DATE_TIME_RE = /^(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2})(?::(\d{2}))?/;

/** 解析不出来的串原样返回：宁可让脏数据可见，也不能把值吞成 "—" 让人以为没有 */
export function formatDateTime(value: string | null | undefined): string {
  if (!value) return '—';
  const matched = DATE_TIME_RE.exec(value);
  if (!matched) return value;
  const [, year, month, day, hour, minute] = matched;
  return `${year}-${month}-${day} ${hour}:${minute}`;
}
