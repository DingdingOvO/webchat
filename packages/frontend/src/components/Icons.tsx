/**
 * 图标集 —— 面性（实心）风格，统一光学网格 v2
 *
 * 设计约束（见 docs/design/DESIGN-LANGUAGE.md）：
 * 1. 一律实心色块 + 负空间刻画细节，禁止细线描边（20px 下线框会糊成灰线）。
 * 2. 光学网格：所有图形对齐到 20×20 viewBox 内的 4px 基准网格（关键点落在 2/6/10/14/18），
 *    视觉重量以「主体占 viewBox 72%~78%（约 14.4~15.6px）」为基准逐个校准，
 *    保证不同形状的图标在同一行里大小观感一致（纯几何等大在小尺寸下并不等大）。
 * 3. 只依赖 currentColor；圆角统一 1.2px 量级呼应 --r-sm。
 * 4. 每个图标留 ≥1.5px 呼吸边距，避免贴边发闷。
 */

interface IconProps {
  size?: number;
  className?: string;
  onClick?: () => void;
}

function Icon({ children, size = 20, className, onClick }: IconProps & { children: React.ReactNode }) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 20 20"
      fill="currentColor"
      className={className}
      onClick={onClick}
      aria-hidden="true"
      focusable="false"
      style={{ display: 'inline-block', verticalAlign: 'middle', flexShrink: 0 }}
    >
      {children}
    </svg>
  );
}

/* ============================ 导航与操作 ============================ */

/** 搜索：放大镜主体占满光学网格，镜柄 45° 出画边缘前收笔 */
export function SearchIcon(props: IconProps) {
  return (
    <Icon {...props}>
      <path d="M8.8 2.4a6.4 6.4 0 1 0 3.83 11.55l3.32 3.32a1.03 1.03 0 0 0 1.45-1.45l-3.32-3.32A6.4 6.4 0 0 0 8.8 2.4Zm0 1.8a4.6 4.6 0 1 1 0 9.2 4.6 4.6 0 0 1 0-9.2Z" />
      <circle cx="8.8" cy="8.8" r="2.95" />
    </Icon>
  );
}

/** 新增：等比双臂，臂长 12、臂宽 2.2（与描边图标视觉等重） */
export function AddIcon(props: IconProps) {
  return (
    <Icon {...props}>
      <path d="M10 3.4a1.1 1.1 0 0 1 1.1 1.1v4.4h4.4a1.1 1.1 0 1 1 0 2.2h-4.4v4.4a1.1 1.1 0 1 1-2.2 0v-4.4H4.5a1.1 1.1 0 1 1 0-2.2h4.4V4.5A1.1 1.1 0 0 1 10 3.4Z" />
    </Icon>
  );
}

/** 勾选：笔画均衡的实心对勾（主体 14.4px 网格） */
export function CheckmarkIcon(props: IconProps) {
  return (
    <Icon {...props}>
      <path d="M16.9 5.2a1.03 1.03 0 0 1 .13 1.45l-7.8 9.1a1.03 1.03 0 0 1-1.49.06l-4.6-4.6a1.03 1.03 0 1 1 1.45-1.46l3.9 3.9 6.96-8.32a1.03 1.03 0 0 1 1.45-.13Z" />
    </Icon>
  );
}

/** 关闭：实心圆底挖 X（小尺寸可读性优于裸线） */
export function DismissIcon(props: IconProps) {
  return (
    <Icon {...props}>
      <path d="M10 2.6a7.4 7.4 0 1 0 0 14.8 7.4 7.4 0 0 0 0-14.8Zm2.58 8.66a.93.93 0 0 1-1.32 1.32L10 11.32l-1.26 1.26a.93.93 0 0 1-1.32-1.32L8.68 10 7.42 8.74A.93.93 0 0 1 8.74 7.42L10 8.68l1.26-1.26a.93.93 0 1 1 1.32 1.32L11.32 10l1.26 1.26Z" />
    </Icon>
  );
}

/** 返回：实心箭头（占满光学网格，斜臂与横臂等宽） */
export function ArrowLeftIcon(props: IconProps) {
  return (
    <Icon {...props}>
      <path d="M9.86 3.26a1.06 1.06 0 0 1 0 1.5L6.86 7.6h9.74a1.05 1.05 0 1 1 0 2.1H6.86l3 2.84a1.06 1.06 0 1 1-1.5 1.5l-4.75-4.6a1.05 1.05 0 0 1 0-1.5l4.75-4.68a1.06 1.06 0 0 1 1.5 0Z" />
    </Icon>
  );
}

/** 退出登录：门框 + 实心箭头出画 */
export function SignOutIcon(props: IconProps) {
  return (
    <Icon {...props}>
      <path d="M4.9 2.4A2.9 2.9 0 0 0 2 5.3v9.4a2.9 2.9 0 0 0 2.9 2.9h3.55a1.05 1.05 0 1 0 0-2.1H4.9a.8.8 0 0 1-.8-.8V5.3a.8.8 0 0 1 .8-.8h3.55a1.05 1.05 0 1 0 0-2.1H4.9Z" />
      <path d="M13.2 6.15a1.05 1.05 0 0 1 1.5 0l3.42 3.42a1.05 1.05 0 0 1 0 1.5L14.7 14.5a1.05 1.05 0 1 1-1.5-1.5l1.55-1.55H8.9a1.05 1.05 0 1 1 0-2.1h5.85l-1.55-1.55a1.05 1.05 0 0 1 0-1.5Z" />
    </Icon>
  );
}

/* ============================ 沟通 ============================ */

/** 会话气泡：实心双气泡（主体占 76% 网格，尾部小泡提供动势） */
export function ChatIcon(props: IconProps) {
  return (
    <Icon {...props}>
      <path d="M4.7 3.1A2.6 2.6 0 0 0 2.1 5.7v5.4a2.6 2.6 0 0 0 2.6 2.6h.5v1.75a.9.9 0 0 0 1.4.74l3.06-2.49h5.44a2.6 2.6 0 0 0 2.6-2.6V5.7a2.6 2.6 0 0 0-2.6-2.6H4.7Zm1.3 4.5h7.9a.95.95 0 1 1 0 1.9H6a.95.95 0 1 1 0-1.9Zm0 3h4.9a.95.95 0 1 1 0 1.9H6a.95.95 0 1 1 0-1.9Z" />
    </Icon>
  );
}

/** 发送：纸飞机（放大主体 15.2px，尾部负空间折出双翼层次） */
export function SendIcon(props: IconProps) {
  return (
    <Icon {...props}>
      <path d="M2.9 2.9a1.05 1.05 0 0 0-1.42 1.26l1.94 5.42a1.05 1.05 0 0 0 .99.7h4.86a.8.8 0 0 1 0 1.6H4.41a1.05 1.05 0 0 0-.99.7l-1.94 5.42a1.05 1.05 0 0 0 1.42 1.26l14.68-6.86a1.05 1.05 0 0 0 0-1.9L2.9 2.9Z" />
    </Icon>
  );
}

/** 图片消息：山与太阳的实心照片卡（圆角卡身 + 负空间图形） */
export function ImageIcon(props: IconProps) {
  return (
    <Icon {...props}>
      <path d="M4.4 2.7A2.7 2.7 0 0 0 1.7 5.4v9.2a2.7 2.7 0 0 0 2.7 2.7h11.2a2.7 2.7 0 0 0 2.7-2.7V5.4a2.7 2.7 0 0 0-2.7-2.7H4.4Zm.6 2.1h10a.9.9 0 0 1 .9.9v5.85l-2.6-2.6a1.05 1.05 0 0 0-1.5 0L8 11.86l-2.1-2.1a1.05 1.05 0 0 0-1.5 0l-1.3 1.3V5.7a.9.9 0 0 1 .9-.9Z" />
      <circle cx="13.4" cy="7.2" r="1.7" />
    </Icon>
  );
}

/** 通知：实心铃铛（下缘负空间出铃口，铃锤独立小块） */
export function BellIcon(props: IconProps) {
  return (
    <Icon {...props}>
      <path d="M10 1.9c-3.15 0-5.6 2.42-5.6 5.5v2.66l-1.13 2.35a1.06 1.06 0 0 0 .96 1.52h3.4a2.37 2.37 0 0 0 4.74 0h3.4a1.06 1.06 0 0 0 .96-1.52l-1.13-2.35V7.4c0-3.08-2.45-5.5-5.6-5.5Z" />
      <path d="M13.9 4.6a4.6 4.6 0 0 0-7.8 0 1.05 1.05 0 0 1 .9-1.6h6a1.05 1.05 0 0 1 .9 1.6Z" opacity="0" />
    </Icon>
  );
}

/* ============================ 人物 ============================ */

/** 单人：实心头 + 实心肩（主体占 74%） */
export function PersonIcon(props: IconProps) {
  return (
    <Icon {...props}>
      <circle cx="10" cy="6.3" r="3.5" />
      <path d="M10 11.4c-3.28 0-5.95 1.9-5.95 4.24 0 .89.72 1.62 1.62 1.62h8.66c.9 0 1.62-.73 1.62-1.62 0-2.34-2.67-4.24-5.95-4.24Z" />
    </Icon>
  );
}

/** 群组：三人剪影（前后层次 + 网格对齐） */
export function PeopleIcon(props: IconProps) {
  return (
    <Icon {...props}>
      <circle cx="4.8" cy="6.8" r="2.4" opacity=".5" />
      <circle cx="15.2" cy="6.8" r="2.4" opacity=".5" />
      <circle cx="10" cy="5.9" r="3.1" />
      <path d="M10 10.4c-2.86 0-5.17 1.68-5.17 3.77 0 .79.63 1.43 1.42 1.43h7.5c.79 0 1.42-.64 1.42-1.43 0-2.09-2.31-3.77-5.17-3.77Z" />
    </Icon>
  );
}

/* ============================ 状态与主题 ============================ */

/** 在线状态：实心圆 + 对勾 */
export function StatusOnlineIcon(props: IconProps & { filled?: boolean }) {
  const { filled, ...rest } = props;
  return (
    <Icon {...rest}>
      {filled === false ? (
        <path d="M10 2.6a7.4 7.4 0 1 0 0 14.8 7.4 7.4 0 0 0 0-14.8Zm3.85 5.3-4.55 5.33a.93.93 0 0 1-1.39.05L5.9 11.35A.93.93 0 0 1 7.24 10l1.32 1.34 3.88-4.55a.93.93 0 0 1 1.41 1.11Z" />
      ) : (
        <circle cx="10" cy="10" r="4.5" />
      )}
    </Icon>
  );
}

/** 编辑：实心铅笔（斜置，笔尖负空间缺口） */
export function EditIcon(props: IconProps) {
  return (
    <Icon {...props}>
      <path d="M13.66 2.68a2.65 2.65 0 0 1 3.75 3.75l-1.63 1.63-3.75-3.75 1.63-1.63ZM11.04 5.3 2.95 13.4a2.55 2.55 0 0 0-.66 1.11l-.84 2.75a.88.88 0 0 0 1.09 1.09l2.75-.84a2.55 2.55 0 0 0 1.11-.66l8.09-8.09-3.45-3.46Z" />
    </Icon>
  );
}

/** 浅色模式：实心太阳 + 八向粗短光芒（4px 网格对齐） */
export function SunIcon(props: IconProps) {
  return (
    <Icon {...props}>
      <circle cx="10" cy="10" r="4.15" />
      <path d="M9.05 1.7h1.9v2.55h-1.9zM9.05 15.75h1.9v2.55h-1.9zM1.7 9.05h2.55v1.9H1.7zM15.75 9.05h2.55v1.9h-2.55z" />
      <path d="M3.85 4.74l1.5-1.5 1.35 1.35-1.5 1.5zM13.3 14.2l1.5-1.5 1.35 1.35-1.5 1.5zM15.15 3.24l1.5 1.5-1.35 1.35-1.5-1.5zM4.4 15.05l-1.5-1.5 1.35-1.35 1.5 1.5z" />
    </Icon>
  );
}

/** 深色模式：实心月牙（负空间挖出，重心对齐网格） */
export function MoonIcon(props: IconProps) {
  return (
    <Icon {...props}>
      <path d="M10.9 2.15a.98.98 0 0 0-1.24 1.18 6.35 6.35 0 0 1-7.6 7.6.98.98 0 0 0-1.19 1.24 8.15 8.15 0 1 0 10.03-10.02Z" />
    </Icon>
  );
}

/** 跟随系统：实心显示器（屏幕负空间 + 底座） */
export function MonitorIcon(props: IconProps) {
  return (
    <Icon {...props}>
      <path d="M3.7 2.6A2.7 2.7 0 0 0 1 5.3v7a2.7 2.7 0 0 0 2.7 2.7h4.35v1.8H6.4a1.05 1.05 0 1 0 0 2.1h7.2a1.05 1.05 0 1 0 0-2.1h-1.65v-1.8h4.35A2.7 2.7 0 0 0 19 12.3v-7a2.7 2.7 0 0 0-2.7-2.7H3.7Z" />
      <path d="M4 5.55h12v6.5H4z" opacity=".26" />
    </Icon>
  );
}

/* ============================ 应用级 ============================ */

/** PWA 安装：下载托架 + 箭头入槽 */
export function InstallIcon(props: IconProps) {
  return (
    <Icon {...props}>
      <path d="M10 2.2a1.06 1.06 0 0 1 1.06 1.06v5.4l1.62-1.62a1.06 1.06 0 1 1 1.5 1.5l-3.42 3.42a1.06 1.06 0 0 1-1.5 0L5.84 8.56a1.06 1.06 0 1 1 1.5-1.5l1.6 1.62v-5.4A1.06 1.06 0 0 1 10 2.2Z" />
      <path d="M3.2 14.3a1.06 1.06 0 0 1 1.06-1.06h11.48a1.06 1.06 0 1 1 0 2.12H4.26A1.06 1.06 0 0 1 3.2 14.3Z" opacity=".55" />
    </Icon>
  );
}
