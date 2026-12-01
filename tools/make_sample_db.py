#!/usr/bin/env python3
"""生成用于测试「拾页」的样本数据库（严格对齐 prompt-android-shiye.md 里的 schema）。

用法:
    python tools/make_sample_db.py --out sample/sample.db --articles 120
"""
import argparse
import json
import os
import random
import sqlite3
import uuid
from datetime import datetime, timedelta, timezone

SITES = [
    ("少数派", "sspai.com", "https://sspai.com"),
    ("阮一峰的网络日志", "ruanyifeng.com", "https://www.ruanyifeng.com"),
    ("掘金", "juejin.cn", "https://juejin.cn"),
    ("机核", "gcores.com", "https://www.gcores.com"),
]

CATEGORIES = [
    ("效率", "efficiency"), ("前端", "frontend"), ("生活", "life"),
    ("游戏", "game"), ("随笔", "essay"), ("数据库", "database"),
]

TITLES = [
    "斗罗大陆：一部网文的十年",
    "用 SQLite 手写一个离线阅读器",
    "为什么我把所有笔记都搬回了本地",
    "Compose 里的滚动性能优化清单",
    "Jetpack Compose 折叠标题栏实践",
    "重读《斗罗大陆》之后的一些想法",
    "STRICT 表与类型系统：SQLite 的现代玩法",
    "一个人维护采集系统的三年",
    "把网页变成可以慢慢读的东西",
    "关于信息过载的一点自救",
    "在 Android 上做本地全文搜索",
    "WAL 模式下的只读陷阱",
    "为什么分页要用 keyset 而不是 offset",
    "写给自己的阅读器",
    "把 60MB 的数据库塞进手机",
]

PARAGRAPHS = [
    "这个功能最初只是为了解决一个很小的麻烦：收藏了几百篇文章，却从来没有再打开过。",
    "大多数阅读器的设计假设是「你会一直在线」。但真正适合深度阅读的场景，往往是没有网络的那几个小时——地铁、飞机、深夜。",
    "所以我把整条链路倒过来做：先采集，再清洗，最后导出成一份 SQLite 文件，让它躺在手机里，随时可以打开。",
    "技术上没有太多花哨的东西。原生 SQLite，手写 DAO，列表只取必要字段，正文按空行分段渲染。",
    "唯一需要小心的是边界情况：站点被删掉了，文章还在；栏目改名字了，历史数据还指着旧的 id；有的文章只有标题，正文还在队列里。",
    "这些情况在演示数据里永远是干净的，在真实数据里却是常态。所以所有关联查询都必须用 LEFT JOIN，取不到名字就显示「未知来源」，而不是把整行丢掉。",
    "分页用的是 keyset：WHERE id < ? ORDER BY id DESC LIMIT 30。深页不会变慢，代价是不能随机跳到第 50 页——但对阅读器来说，这个代价可以接受。",
    "搜索就是 LIKE，转义用户输入里的 % 和 _，一千篇文章、平均 24KB 正文，全表扫描一百多毫秒，够用了。",
    "如果哪天真的慢到不可接受，再上 FTS5。过早优化是另一种形式的懒惰。",
    "删除是唯一会写库的操作，所以做得格外小心：先整行读进内存，删完给一个撤销入口，一次操作内有效。",
    "阅读这件事本身没有变，变的只是我们和文字之间的距离。把距离缩短一点，就够了。",
]


def iso(dt: datetime) -> str:
    return dt.astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%S.") + f"{dt.microsecond // 1000:03d}Z"


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", default="sample/sample.db")
    parser.add_argument("--articles", type=int, default=120)
    parser.add_argument("--drop-html", action="store_true", help="不写入 rawHtml（体积更小）")
    parser.add_argument("--user-version", type=int, default=1)
    parser.add_argument("--seed", type=int, default=7)
    args = parser.parse_args()

    random.seed(args.seed)
    os.makedirs(os.path.dirname(args.out) or ".", exist_ok=True)
    if os.path.exists(args.out):
        os.remove(args.out)

    conn = sqlite3.connect(args.out)
    conn.execute("PRAGMA journal_mode=WAL")
    conn.execute("PRAGMA page_size=4096")

    conn.executescript(
        """
        CREATE TABLE "site" (
          "id" INTEGER PRIMARY KEY AUTOINCREMENT,
          "name" TEXT, "domain" TEXT, "baseUrl" TEXT, "pluginName" TEXT,
          "status" TEXT, "description" TEXT, "createdAt" TEXT, "updatedAt" TEXT
        ) STRICT;

        CREATE TABLE "category" (
          "id" INTEGER PRIMARY KEY AUTOINCREMENT,
          "siteId" INTEGER, "name" TEXT, "code" TEXT, "listUrl" TEXT,
          "ruleId" INTEGER, "enabled" INTEGER, "parentId" INTEGER, "createdAt" TEXT
        ) STRICT;

        CREATE TABLE "article" (
          "id" INTEGER PRIMARY KEY AUTOINCREMENT,
          "createdAt" TEXT, "updatedAt" TEXT,
          "siteId" INTEGER, "categoryId" INTEGER, "taskId" INTEGER,
          "title" TEXT, "url" TEXT,
          "author" TEXT, "summary" TEXT,
          "content" TEXT, "rawHtml" TEXT,
          "coverUrl" TEXT, "extra" TEXT,
          "detailStatus" TEXT, "articleTime" TEXT
        ) STRICT;

        CREATE UNIQUE INDEX "ux_article_url" ON "article" ("url");
        CREATE INDEX "ix_article_site" ON "article" ("siteId");
        CREATE INDEX "ix_article_category" ON "article" ("categoryId");
        """
    )

    now = datetime.now(timezone.utc)

    for i, (name, domain, base) in enumerate(SITES, start=1):
        conn.execute(
            'INSERT INTO "site" (id, name, domain, baseUrl, pluginName, status, description, createdAt, updatedAt) '
            "VALUES (?,?,?,?,?,?,?,?,?)",
            (i, name, domain, base, f"{domain.split('.')[0]}-plugin", "active", "样本站点", iso(now), iso(now)),
        )

    cid = 1
    for site_id in range(1, len(SITES) + 1):
        for name, code in CATEGORIES[:3] if site_id == 1 else CATEGORIES[3:5]:
            conn.execute(
                'INSERT INTO "category" (id, siteId, name, code, listUrl, ruleId, enabled, parentId, createdAt) '
                "VALUES (?,?,?,?,?,?,?,?,?)",
                (cid, site_id, f"{name}{site_id}", f"{code}-{site_id}", f"https://{SITES[site_id-1][1]}/{code}",
                 1, 1, None, iso(now)),
            )
            cid += 1

    statuses = ["collected"] * 7 + ["pending"] * 2 + ["failed"]
    for i in range(1, args.articles + 1):
        site_id = random.randint(1, len(SITES))
        # 故意留一部分文章没有 siteId / categoryId，用来验证 LEFT JOIN 与「未知来源」
        if i % 17 == 0:
            site_id = None
        category_id = None
        if site_id is not None:
            rows = conn.execute('SELECT id FROM "category" WHERE siteId = ?', (site_id,)).fetchall()
            if rows:
                category_id = random.choice(rows)[0]

        base_title = random.choice(TITLES)
        title = f"{base_title}（{i}）" if i % 3 else base_title
        created = now - timedelta(days=random.randint(0, 120), minutes=random.randint(0, 1440))
        article_time = None if i % 23 == 0 else created - timedelta(hours=random.randint(1, 72))

        para_count = random.randint(3, len(PARAGRAPHS))
        body = "\n\n".join(random.sample(PARAGRAPHS, para_count))
        if i % 5 == 0:
            body = ""  # 正文为空 → 列表要回退到 content 截取
        summary = "" if i % 4 == 0 else body.split("\n\n")[0][:80]

        extra = None
        if i % 6 == 0:
            extra = json.dumps({"wordCount": random.randint(1200, 6000), "lang": "zh", "source": "rss"}, ensure_ascii=False)
        elif i % 11 == 0:
            extra = "{}"

        cover = None
        if i % 4 == 1:
            cover = f"https://picsum.photos/seed/shiye{i}/240/240"

        raw_html = None if args.drop_html else f"<article><h1>{title}</h1><p>{body[:200]}</p></article>"

        conn.execute(
            'INSERT INTO "article" (createdAt, updatedAt, siteId, categoryId, taskId, title, url, author, summary, '
            'content, rawHtml, coverUrl, extra, detailStatus, articleTime) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)',
            (
                iso(created), iso(created), site_id, category_id, random.randint(1, 5), title,
                f"https://example.com/a/{uuid.uuid4().hex}", random.choice(["张三", "李四", "佚名", None]),
                summary, body, raw_html, cover, extra, random.choice(statuses),
                iso(article_time) if article_time else None,
            ),
        )

    conn.execute(f"PRAGMA user_version = {args.user_version}")
    conn.commit()
    count = conn.execute('SELECT COUNT(*) FROM "article"').fetchone()[0]
    conn.execute("PRAGMA journal_mode=DELETE")
    conn.commit()
    conn.close()

    size = os.path.getsize(args.out)
    print(f"OK  {args.out}  articles={count}  size={size/1024:.1f} KB")


if __name__ == "__main__":
    main()
