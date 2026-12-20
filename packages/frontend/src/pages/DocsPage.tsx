import apiMd from '@docs/api/README.md';
import deployMd from '@docs/deploy/README.md';
import designMd from '@docs/design/README.md';
// 导入 docs.config.json
import docsConfig from '@docs/docs.config.json';
// 导入 markdown 文件（webpack asset/source 会导入为字符串）
import overviewMd from '@docs/overview/README.md';
import quickstartMd from '@docs/quickstart/README.md';
import techMd from '@docs/tech/README.md';
import { Marked, Renderer } from 'marked';
import { useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import type { DocsConfig, Section } from '../types/docs';
import styles from './DocsPage.module.css';

const config = docsConfig as DocsConfig;

const mdMap: Record<string, string> = {
  overview: overviewMd,
  quickstart: quickstartMd,
  api: apiMd,
  design: designMd,
  tech: techMd,
  deploy: deployMd,
};

// 简单但够用的锚点 slug
function slugify(text: string): string {
  return text
    .trim()
    .toLowerCase()
    .replace(/\s+/g, '-')
    .replace(/[^\w\u4e00-\u9fff-]/g, '');
}

export default function DocsPage() {
  const [activeSection, setActiveSection] = useState('overview');
  /* 当前激活的子章节（右侧「本页内容」与左侧侧栏共用），供高亮。
     activeSection 始终保持 section 级 id——正文渲染取的就是它。 */
  const [activeChild, setActiveChild] = useState<string | null>(null);

  // 创建带自定义 heading 渲染的 marked 实例
  const marked = useMemo(() => {
    const renderer = new Renderer();
    renderer.heading = ({ tokens, depth }: { tokens: any; depth: number }) => {
      const text = tokens.map((t: any) => t.text || t.raw || '').join('');
      const id = slugify(text);
      return `<h${depth} id="${id}">${text}</h${depth}>`;
    };
    const m = new Marked({
      gfm: true,
      breaks: true,
      renderer,
    });
    return m;
  }, []);

  // 渲染当前章节
  const currentMd = mdMap[activeSection];
  const html = useMemo(() => {
    if (!currentMd) return '<p>加载中...</p>';
    try {
      return marked.parse(currentMd) as string;
    } catch {
      return '<p>渲染失败</p>';
    }
  }, [currentMd, marked]);

  /* 点击子章节：正文保持在所属 section（此前把 activeSection 设成子 id，
     mdMap 查不到 → 正文永久「加载中...」），滚动目标换成真实锚点（标题 slug）。 */
  const scrollToChild = (section: Section, child: { id: string; title: string }) => {
    setActiveSection(section.id);
    setActiveChild(child.id);
    const anchor = slugify(child.title);
    requestAnimationFrame(() => {
      const el = document.getElementById(anchor);
      if (el) {
        el.scrollIntoView({ behavior: 'smooth' });
      } else {
        document.querySelector(`.${styles.content}`)?.scrollTo({ top: 0, behavior: 'smooth' });
      }
    });
  };

  const scrollToSection = (section: Section) => {
    setActiveSection(section.id);
    setActiveChild(null);
    document.querySelector(`.${styles.content}`)?.scrollTo({ top: 0, behavior: 'smooth' });
  };

  return (
    <div className={styles.page}>
      {/* =============== Topbar =============== */}
      <header className={styles.topbar}>
        <div className={styles.topbarInner}>
          <Link to="/" className={styles.topbarBrand}>
            <span className={styles.topbarLogo}>W</span>
            <span className={styles.topbarTitle}>WebChat</span>
            <span className={styles.topbarBadge}>文档 v1.0</span>
          </Link>
          <nav className={styles.topbarNav}>
            <Link to="/" className={styles.topbarLink}>
              首页
            </Link>
            <span className={styles.topbarLinkActive}>文档</span>
            <Link to="/feedback" className={styles.topbarLink}>
              反馈
            </Link>
            <Link to="/login" className={styles.topbarLink}>
              登录
            </Link>
          </nav>
        </div>
      </header>

      <div className={styles.layout}>
        {/* =============== Left sidebar =============== */}
        <aside className={styles.sidebar}>
          <nav className={styles.sidebarNav}>
            {config.sections.map((section: Section) => (
              <div key={section.id} className={styles.sidebarGroup}>
                <a
                  href={`#${section.id}`}
                  className={styles.sidebarGroupTitle}
                  onClick={(e) => {
                    e.preventDefault();
                    scrollToSection(section);
                  }}
                >
                  {section.title}
                </a>
                {section.children.map((child) => (
                  <a
                    key={child.id}
                    href={`#${child.id}`}
                    className={`${styles.sidebarItem} ${
                      activeSection === section.id && activeChild === child.id ? styles.sidebarItemActive : ''
                    }`}
                    onClick={(e) => {
                      e.preventDefault();
                      scrollToChild(section, child);
                    }}
                  >
                    {child.title}
                  </a>
                ))}
              </div>
            ))}
          </nav>
        </aside>

        {/* =============== Main content =============== */}
        <main className={styles.content}>
          <article className={styles.article} dangerouslySetInnerHTML={{ __html: html }} />

          {/* =============== Right sidebar =============== */}
          <aside className={styles.onThisPage}>
            <span className={styles.onThisPageTitle}>本页内容</span>
            <div className={styles.onThisPageList}>
              {config.sections
                .find((s) => s.id === activeSection)
                ?.children.map((child) => (
                  <a
                    key={child.id}
                    href={`#${child.id}`}
                    className={`${styles.onThisPageItem} ${
                      activeChild === child.id ? styles.onThisPageItemActive : ''
                    }`}
                    onClick={(e) => {
                      e.preventDefault();
                      const section = config.sections.find((s) => s.id === activeSection);
                      if (section) scrollToChild(section, child);
                    }}
                  >
                    {child.title}
                  </a>
                ))}
            </div>
          </aside>
        </main>
      </div>
    </div>
  );
}
