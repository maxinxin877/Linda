// minicoze-web/src/components/AuthPageShell.tsx
import { Fragment, type ReactNode } from 'react';
import { Card, Typography, Grid, theme } from 'antd';
import LingDaLogo from '../assets/lingda-logo-refined.svg?react';

const { Title, Text } = Typography;

const BRAND_TITLE = 'Welcome to 灵搭 LingDa';
const BRAND_SLOGAN = '专为创造者打造的「智能体工坊」，让想象与 AI 并进，让搭建充满「乐趣」与「惊喜」';

/** 逐字浮现的节拍（ms）：标题 36ms 一个字，中文比英文密所以 slogan 走 18ms，两行之间停 220ms */
const TITLE_CHAR_STEP = 36;
const SLOGAN_CHAR_STEP = 18;
const SLOGAN_START_DELAY = BRAND_TITLE.length * TITLE_CHAR_STEP + 220;

/**
 * 登录页与注册页共用的整屏外壳：左半屏品牌文案 + logo、右半屏卡片。
 *
 * 底色与那层圈圈都是 index.css 里的 .auth-shell / .auth-bg，浅深两套蓝渐变各一组变量。
 */
export default function AuthPageShell({
  cardTitle,
  cardSubtitle,
  children
}: {
  cardTitle: string;
  cardSubtitle: string;
  children: ReactNode;
}) {
  const screens = Grid.useBreakpoint();
  const { token } = theme.useToken();

  // 窄屏（<768）没有左半屏：手机上整屏只留表单，不为品牌图把卡片挤下去
  const showBrandPanel = !!screens.md;

  return (
    <div
      className="auth-shell"
      style={{
        minHeight: '100vh',
        display: 'flex'
      }}
    >
      {/* 底色与圈圈装饰全在 index.css 的 .auth-shell / .auth-bg 里，纯视觉层不参与交互 */}
      <div className="auth-bg" aria-hidden="true">
        <span className="auth-bg__orbit" />
        <span className="auth-bg__orbit auth-bg__orbit--outer" />
      </div>

      {showBrandPanel && <BrandPanel />}

      <div
        style={{
          flex: 1,
          minWidth: 0,
          display: 'flex',
          alignItems: 'center',
          justifyContent: 'center',
          padding: '32px 24px'
        }}
      >
        <Card
          style={{
            width: 400,
            maxWidth: '100%',
            boxShadow: token.boxShadowSecondary
          }}
        >
          <div style={{ textAlign: 'center', marginBottom: 24 }}>
            <Title level={3} style={{ margin: 0 }}>{cardTitle}</Title>
            <Text type="secondary">{cardSubtitle}</Text>
          </div>

          {children}
        </Card>
      </div>
    </div>
  );
}

/*
 * 文字一律不写死色值：底是 index.css 里浅、深两套蓝渐变，
 * 而标题和正文的颜色由 antd token 按主题给，写死粉时代那几个色值，
 * 深色模式下就会变成浅字压浅底。
 */
function BrandPanel() {
  return (
    <div
      style={{
        width: '50%',
        minWidth: 360,
        boxSizing: 'border-box',
        /*
         * 垂直锚点读的是 index.css 里 .auth-shell 的 --auth-orbit-y，
         * 想让整组（圈 + logo + 文字）上下移动只改那一处变量。
         * 减掉的 372 = 外圈半径 210 + 16 呼吸 + logo 自身高 146（480 / 3.294），
         * 正好把 logo 底边停在虚线圈外面。下面那个 marginBottom 是「文字离圆心多高」的旋钮：
         * 194 会把标题中心精确压回圆心（实测只差 +0.3px），现在按拍板收小到 160，
         * 让 Welcome 落在圆心上方约 34px，往哪边调就是文字往哪边移，圈和 logo 都不跟着动。
         * 改圈直径、logo 宽或标题字号时，这两个数都要重算。
         * 外面套 max(24px, …) 是保命的：笔记本窗口（1366x768 视口高约 640、1280x720 约 590）
         * 算出来是负数，负 padding 非法会让整条声明被丢弃，连左右 48px 一起没了，logo 直接贴左边缘。
         */
        padding: 'max(24px, calc(var(--auth-orbit-y) - 372px)) 48px 0',
        display: 'flex',
        flexDirection: 'column',
        alignItems: 'center',
        textAlign: 'center'
      }}
    >
      <LingDaLogo style={{ width: 480, height: 'auto', maxWidth: '100%', marginBottom: 160 }} />
      <Title level={1} style={{ margin: '0 0 12px', fontSize: 54, maxWidth: 620 }}>
        <RevealText text={BRAND_TITLE} step={TITLE_CHAR_STEP} startDelay={0} />
      </Title>
      <Text style={{ fontSize: 16, maxWidth: 420 }}>
        <RevealText text={BRAND_SLOGAN} step={SLOGAN_CHAR_STEP} startDelay={SLOGAN_START_DELAY} />
      </Text>
    </div>
  );
}

/*
 * 逐字浮现：每个字一个 span，animation-delay 按它在原句里的位置递增。
 *
 * 为什么要先按空格切成词、再在词内部拆字：inline-block 的 span 是一个个原子块，
 * 行与行的断点会落在任意两个字母之间，窄一点的窗口上 Welcome 会被从单词中间劈开。
 * 词外面套一层 nowrap 的 span，断行就只发生在空格处。
 * 空格本身不渲染成真字符（会被折叠成 0 宽），用 \u00A0 顶位，并跟着它后面那个字一起出场。
 *
 * key 用字符在原句里的下标：文案是写死的常量，不增删不重排，下标就是稳定身份。
 */
function RevealText({ text, step, startDelay }: { text: string; step: number; startDelay: number }) {
  const words: { ch: string; i: number }[][] = [];
  let current: { ch: string; i: number }[] = [];
  Array.from(text).forEach((ch, i) => {
    if (ch === ' ') {
      if (current.length) words.push(current);
      current = [];
      return;
    }
    current.push({ ch, i });
  });
  if (current.length) words.push(current);

  return (
    <>
      {words.map((word, wi) => (
        <Fragment key={wi}>
          {wi > 0 && (
            <span
              key={`space-${word[0].i}`}
              className="login-reveal-char"
              style={{ animationDelay: `${startDelay + (word[0].i - 1) * step}ms` }}
            >
              {'\u00A0'}
            </span>
          )}
          <span style={{ display: 'inline-block', whiteSpace: 'nowrap' }}>
            {word.map(({ ch, i }) => (
              <span key={i} className="login-reveal-char" style={{ animationDelay: `${startDelay + i * step}ms` }}>
                {ch}
              </span>
            ))}
          </span>
        </Fragment>
      ))}
    </>
  );
}
