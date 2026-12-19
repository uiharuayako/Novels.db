<div align="center">
  <img src="static/novels-db.svg" width="76" height="76" alt="Novels.db 标志">
  <h1>Novels.db <sup>ND</sup></h1>
  <p><strong>面向超大规模小说数据库的全文检索阅读器</strong></p>
  <p><strong>简体中文</strong> · <a href="README.en.md">English</a></p>
  <p>
    <a href="https://github.com/uiharuayako/Novels.db/releases/latest"><img alt="下载 Android APK" src="https://img.shields.io/github/v/release/uiharuayako/Novels.db?filter=android-v%2A&amp;style=flat-square&amp;label=Android%20APK&amp;logo=android&amp;logoColor=white&amp;color=315b46"></a>
    <a href="https://github.com/uiharuayako/Novels.db/pkgs/container/novels.db"><img alt="GHCR 容器镜像" src="https://img.shields.io/badge/Docker-GHCR-315f82?style=flat-square&amp;logo=docker&amp;logoColor=white"></a>
    <a href="https://github.com/uiharuayako/Novels.db/actions/workflows/container.yml"><img alt="容器构建状态" src="https://img.shields.io/github/actions/workflow/status/uiharuayako/Novels.db/container.yml?branch=master&amp;style=flat-square&amp;label=Container%20CI&amp;logo=githubactions&amp;logoColor=white"></a>
  </p>
  <p><a href="#快速开始">部署服务端</a> · <a href="#android-客户端">Android 客户端</a> · <a href="docs/README.md">文档</a> · <a href="#欢迎参与">参与贡献</a></p>
</div>

**Novels.db（ND）** 主要基于 [recoll-webui](https://framagit.org/medoc92/recollwebui)，由 [Recoll](https://www.recoll.org/) 提供全文索引与检索。记得一句对白，却忘了书名？搜索正文，打开命中的小说，加入书架，下次接着上次的位置读。

项目面向超大规模小说库的检索与阅读，实际容量和查询表现取决于文库、Recoll 索引与部署资源。应用可直接使用现有索引，也可由管理员在网页上建立和维护索引。

![Novels.db 发现页的全文搜索和每日推荐书单](docs/images/discovery.png)

## Android 客户端

在 Android 8.0 或更高版本的手机、平板和墨水屏设备上安装 [正式签名 APK](https://github.com/uiharuayako/Novels.db/releases/latest)。打开「连接实例」，填入现有 Novels.db 的完整地址，例如 `https://example.org/library/`，再用原账号登录。

- **发现与文件**　原生「发现」搜索需要服务端 0.2.0 或更新版本。「网页发现」提供实例的推荐与筛选，也可连接旧版服务端。
- **下载入架**　在「Today」「发现」或「更多 → 文件」点开支持的小说，App 先保存原件到本机书架再打开。TXT 和 Markdown 原文支持本机分页续读，单文件上限 32 MiB。
- **历史与统计**　在「更多 → 历史」重开本机书籍或重新执行账号里的搜索。「阅读分析」展示本机累计时长、阅读次数、书架本数和下载情况。
- **沉浸阅读**　顶部保留系统时间与电量，底栏只显示进度。点左侧或向右滑后退，点右侧或向左滑前进。支持 Page Up / Page Down、左右方向键，也可在「更多 → 设置」开启音量键翻页和墨水屏高对比灰阶。

<p align="center">
  <img src="docs/images/android-today.png" width="248" alt="Novels.db Android Today 每日推荐">
  <img src="docs/images/android-search.png" width="248" alt="Novels.db Android 在线全文搜索">
  <img src="docs/images/android-eink.png" width="248" alt="Novels.db Android 离线书库的墨水屏分页">
</p>

安装、格式支持和自建 APK 的步骤见 [Android 使用指南](android/README.md)。

## 从检索到阅读

| 能力 | 你可以做什么 |
| --- | --- |
| 全文检索 | 使用 Recoll 查询语法、短语、目录与日期筛选；查看命中摘要，导出 CSV / JSON。 |
| 词库速查 | 按角色的命中文件数浏览原神、明日方舟文档，或上传自己的 JSON 词库。 |
| 每日推荐 | Web 首页和 Android 的 Today 将随机推荐、个人搜索推荐和小说七日榜合并为一张书单，可按来源筛选。 |
| 个人书架 | 收藏单本或整个文件夹，在网格、列表之间切换，继续上次的阅读。 |
| 连续阅读 | 在浏览器中阅读 TXT、EPUB、PDF 等格式，使用目录、书内搜索、排版设置与专注模式。 |
| 单本下载 | 登录后在文件浏览、搜索结果或阅读器工具栏下载原文件。文件夹阅读时只下载当前打开的一本。 |
| 账号与同步 | 按账号保存书架、历史、阅读位置和偏好；多设备位置冲突可手动选择。 |
| 链接分享 | 分享单本或文件夹，设置有效期，也可随时取消。 |

### 看看实际界面

以下截图来自本应用的真实运行页面，使用临时 Recoll 索引、独立账号和原创演示小说，不包含个人文库数据。界面目前以简体中文为主，适配桌面和手机。

**搜到故事里的那一句。** 命中摘要、目录筛选与阅读入口放在一起。

![全文搜索结果：小说标题、关键词命中和阅读操作](docs/images/search.png)

**把想读的书留下来。** 书架保存收藏与阅读进度。

![个人书架列表：小说、已同步进度与继续阅读](docs/images/bookshelf.png)

**打开书，接着读。** 目录、连续正文和阅读设置都在浏览器中。

![小说阅读器：章节目录与暖纸主题的连续正文](docs/images/reader.png)

## 工作方式

```text
小说文件 → Recoll 索引 → Novels.db → 浏览器 / Android
                         └─ SQLite：账号、书架、历史与进度
```

后端使用 Python、Bottle、Waitress 和 SQLite；阅读资源随仓库提供，运行时无需从 CDN 下载。所有账号共享部署者配置的文库，各自保留个人记录。公开分享链接持有人无需登录即可读取被分享内容，请按文库的访问范围配置分享权限。

支持 TXT、Markdown、HTML、XML、MHTML、EPUB、MOBI、AZW / AZW3、FB2、CHM、DOCX、PDF，以及 CBZ / CBR / CBT / CB7。不同格式的排版与定位能力有所差异；CHM 需要 `7z`，扫描 PDF 的文字搜索需要 OCR 文本层。容器内条目的预览和下载见[运维指南](docs/operations.rst)。

Web 阅读器的「目录」先显示当前书附近的 40 本，向上或向下滚动时按需加载相邻页。单独打开 TXT 时列出同层书籍，文件夹阅读还包括子目录。超过 1,000 本也可继续翻阅。

达到 2 MiB 的 HTML、HTM、XHTML 和 Markdown 首次打开时会在服务端分段并缓存。浏览器只加载当前位置附近的正文，保留图文排版、目录、书内跳转和全文搜索。达到同一大小的 DOCX 使用分段正文模式，可下载原件查看完整排版。

## 快速开始

**生产部署推荐 Docker Compose，NAS 可通过 Dockge 管理。** 宿主机需要 Docker Engine、Compose 和小说原文。已有 Recoll 配置和索引可以直接挂载，新文库可按[索引管理](#从网页管理-recoll-索引)在网页初始化。原生 Python 步骤见[开发者运行](#开发者运行原生-python)。

镜像使用 Debian 发行版的 Recoll 与系统 Python，以 `--system-site-packages` 虚拟环境安装现有 `requirements.txt`，包含 CHM 所需的 `7z` 和 Word 预览所需的 LibreOffice Writer。默认身份为数值 `1000:1000`。可调整 UID/GID，UID 必须非零且能读取挂载文件。

### 1. 准备 Docker / Dockge 目录与配置

NAS 推荐将 `compose.yaml` 和 `.env` 放在 **`/mnt/user/appdata/dockge/stacks/recoll-webui/`**。将仓库中的 `compose.yaml` 保存到该目录，后续 Docker 命令均在此目录执行。目录准备和目标恢复示例使用 NAS 的 root 管理终端；普通 Linux 主机先运行 `sudo -i`。

```bash
STACK=/mnt/user/appdata/dockge/stacks/recoll-webui
install -d -m 755 "$STACK" "$STACK/recoll-config"
cd "$STACK"
```

迁移已有文库时，将源端的 **`recoll.conf`** 复制到 `$STACK/recoll-config/`，以及实际使用的 `fields`、`mimemap`、`mimeconf` 等自定义配置。索引直接挂载现有目录，配置中引用的其他自定义文件也须在容器内可读。新文库使用空的配置目录和索引目录。

配置和索引默认只读挂载。原文档和容器根文件系统只读，转换缓存写入 `/tmp`。SQLite、`.secret`、`.registration.json` 及锁文件单独保存在宿主机本地持久目录，**不要放在 SMB/NFS 文库中**。

下面以现有小库为默认示例。容器内保留原 VM 绝对路径，NAS 只调整挂载源。文库身份包含 Recoll 配置目录，文件身份和阅读进度依赖原绝对路径：

| 内容 | 容器内固定路径 | VM 默认宿主路径 | NAS 小库源路径 |
| --- | --- | --- | --- |
| Recoll 配置 | `/home/uiharu/.recoll-novel` | 同左 | `/mnt/user/appdata/dockge/stacks/recoll-webui/recoll-config` |
| 小说原文 | `/mnt/share/migusuper/fastFolder/Novel` | 同左 | `/mnt/migusuper/fastFolder/Novel` |
| Recoll 索引 | `/mnt/share/migusuper/fastFolder/re_index` | 同左 | `/mnt/migusuper/fastFolder/re_index` |
| 应用数据 | `/var/lib/recoll-webui` | 同左 | `/mnt/cache/appdata/recoll-webui/state`（本地磁盘） |

复用上述索引时，保留 `recoll.conf` 中的 `topdirs = /mnt/share/migusuper/fastFolder/Novel` 和 `dbdir = /mnt/share/migusuper/fastFolder/re_index`。在 stack 目录创建 `.env`：

```dotenv
RECOLL_WEBUI_IMAGE=ghcr.io/uiharuayako/novels.db:latest
RECOLL_WEBUI_UID=1000
RECOLL_WEBUI_GID=1000
RECOLL_WEBUI_BIND=127.0.0.1
RECOLL_WEBUI_PORT=8080
RECOLL_CONFIG_SOURCE=/mnt/user/appdata/dockge/stacks/recoll-webui/recoll-config
RECOLL_LIBRARY_SOURCE=/mnt/migusuper/fastFolder/Novel
RECOLL_INDEX_SOURCE=/mnt/migusuper/fastFolder/re_index
RECOLL_STATE_SOURCE=/mnt/cache/appdata/recoll-webui/state
```

其他安装按实际存储调整源路径；`state` 必须是本地文件系统。所有源目录应预先存在，Compose 不会自动创建空目录。确保选定 UID/GID 可遍历配置、索引与文库目录并读取配置文件；需要额外组权限时配置 `group_add`，不要递归修改文库所有权。

```bash
# 在部署主机的管理终端执行，UID/GID 与 .env 一致。
install -d -o 1000 -g 1000 -m 700 /mnt/cache/appdata/recoll-webui/state
chmod 755 "$STACK/recoll-config"
[ ! -f "$STACK/recoll-config/recoll.conf" ] || chmod 644 "$STACK/recoll-config/recoll.conf"
docker compose config --quiet
```

自定义配置文件也需允许所选 UID 读取。符号链接解析后的路径须在容器中可见；其他部署需相应调整固定目标，保持原有文库身份。

### 2. 选择镜像并启动

`compose.yaml` 默认使用 `ghcr.io/uiharuayako/novels.db:latest`。**使用已成功发布且有权拉取的镜像版本**；自行首次发布时先完成 GHCR 发布工作流，或按[本地构建](#本地构建与-ghcr-ci)生成镜像。私有包需先 `docker login ghcr.io`，公开拉取需将包设为 public。选择 GHCR 版本时执行：

```bash
docker compose pull
```

仅全新部署初始化账号；已有账号数据先执行下一节的迁移恢复，跳过 `init`：

```bash
docker compose run --rm webui python manage.py init --username admin
docker compose up -d
```

初始化要求输入 密码（8–128 个字符，且至少包含字母、数字、符号中的两类），首次登录后须改密并重新登录。打开 [http://127.0.0.1:8080/](http://127.0.0.1:8080/)。远程访问可通过宿主机反向代理或 SSH 隧道；直接提供局域网访问时将 `RECOLL_WEBUI_BIND` 改为部署主机地址。HTTPS 反向代理使用 `RECOLL_WEBUI_TRUSTED_PROXIES`、`RECOLL_WEBUI_PROXY_SCHEME=https`，只信任实际代理地址。升级时先备份，然后 `docker compose stop webui`、`docker compose pull`、`docker compose up -d`；重建容器会保留宿主机 `state`。

### 从网页管理 Recoll 索引

已有索引的 NAS 可以直接使用。Recoll 配置和索引挂载默认只读。需要网页管理时，在 stack 的 `.env` 中设置 `RECOLL_INDEX_MOUNTS_READ_ONLY=false`，执行 `docker compose up -d`，并给容器 UID/GID 配置与索引目录的写权限。小说挂载始终使用只读。

管理员从账号菜单进入 **Recoll 索引**，在页面查看任务范围和结果。

- **新文库**。预先创建空的 `RECOLL_CONFIG_SOURCE` 和 `RECOLL_INDEX_SOURCE` 宿主目录。启用写入后选择 **初始化索引**，每行填写一个容器内的文库绝对路径。空配置会将索引写入独立的索引挂载。允许的文库根目录默认为 Compose 的小说挂载路径。增加独立文库时，将目录以只读方式挂载到容器，并设置 `RECOLL_WEBUI_LIBRARY_ROOTS`，以空格分隔容器内的根目录，带空格的路径需加引号。
- **增量刷新**。留空刷新目录会更新主文库的全部 `topdirs`，并遵循 `idxnoautopurge` 等 Recoll 配置。要重扫几个目录，可逐行输入路径，也可以从文件浏览带入第一个目录。定向刷新清理选中范围内的失效文件记录。搬迁整个目录后，可额外勾选清理主文库中已不存在的目录。
- **删除索引**。确认后删除主文库的索引数据，保留原文、Recoll 配置、账号和其他索引。搜索会暂停，直到管理员重新初始化。现有配置的 `dbdir` 在重建时继续生效。

同一文库可以按一级目录分别建索引。保留原来的主配置挂载路径和 `topdirs`，用主配置的 `skippedPaths` 列出要分开的子目录绝对路径。每个子索引单独配置一个 `topdirs` 和一个独立的 `dbdir`。建好并挂载全部索引后，在服务环境变量 `RECOLL_WEBUI_FOLDER_CONFDIRS` 中用空格分隔子索引的容器内配置目录，含空格的路径加引号。不要把同一个索引再加入 `RECOLL_EXTRACONFDIRS`。检索会覆盖整座文库，原路径不变的书籍沿用已有记录。管理页可切换索引，每次只刷新当前索引。此模式下初始化和删除由服务器管理。

### 迁移、备份与恢复

演练使用临时目标目录与独立端口，保留原服务。正式切换时才停止源服务的所有工作进程，并重新导出最终快照，避免漏掉演练后的书架或进度变更。以下命令在源主机以原服务的系统账号、数据库路径和 Python 环境执行：

```bash
set -eu
SOURCE_DB=/actual/service/path/app.sqlite3
BACKUP_DIR=$(mktemp -d)
.venv/bin/python manage.py --db "$SOURCE_DB" backup "$BACKUP_DIR/app.sqlite3"
install -m 600 "$SOURCE_DB.secret" "$BACKUP_DIR/app.sqlite3.secret"
if [ -f "$SOURCE_DB.registration.json" ]; then
  install -m 600 "$SOURCE_DB.registration.json" "$BACKUP_DIR/app.sqlite3.registration.json"
else
  printf '%s\n' '源端没有注册配置文件；恢复时使用缺省关闭状态。'
fi
```

将快照目录安全传到目标主机的 `state/restore/`，保留上述文件名。数据库必须通过 `manage.py backup` 导出，不能直接复制运行中的 SQLite 文件；签名密钥和注册配置不在数据库备份内。

下面在**目标主机的 root 管理终端**执行，普通 Linux 主机先 `sudo -i`；`state/restore` 可能是其他数值 UID 所有的 `0700` 目录，不能用普通操作者的 `if [ -f ... ]` 判断文件是否存在。下例显式复制注册配置，无法读取时立即报错。**仅当源端明确没有该文件时，略过第二条 `install`，并将目标原有的 `.registration.json` 移到挂载目录外备份**，保留缺省关闭状态。恢复已有目标前先备份目标数据库及两个配套文件，并确保所有目标工作进程已停止：

```bash
set -eu
cd /mnt/user/appdata/dockge/stacks/recoll-webui
STATE=/mnt/cache/appdata/recoll-webui/state
docker compose stop webui
install -o 1000 -g 1000 -m 600 "$STATE/restore/app.sqlite3.secret" "$STATE/app.sqlite3.secret"
install -o 1000 -g 1000 -m 600 "$STATE/restore/app.sqlite3.registration.json" "$STATE/app.sqlite3.registration.json"
chown -R 1000:1000 "$STATE"
chmod 700 "$STATE" "$STATE/restore"
docker compose run --rm webui python manage.py restore /var/lib/recoll-webui/restore/app.sqlite3 --workers-stopped
docker compose up -d
```

UID/GID 在命令和 `.env` 中保持一致。恢复保留账号、书架、历史和进度，会撤销旧会话，需要重新登录；不要在恢复前执行 `init` 生成替代密钥。索引保持原样挂载，维护仍由原有外部任务负责。

容器内备份可直接写入持久目录，目的文件必须尚不存在：

```bash
docker compose exec webui python manage.py backup /var/lib/recoll-webui/backup-before-upgrade.sqlite3
```

另行保存同目录的 `app.sqlite3.secret` 和 `app.sqlite3.registration.json`（如存在），以及 Recoll 配置、索引和原文档。

### 本地构建与 GHCR CI

生产推荐使用 GHCR 发布镜像；本地构建在源码目录执行，并在后续 Compose 命令中持续使用同一镜像选择：

```bash
docker build -t recoll-webui:local .
export RECOLL_WEBUI_IMAGE=recoll-webui:local
cd /mnt/user/appdata/dockge/stacks/recoll-webui
docker compose run --rm webui python -c 'from recoll import recoll, rclextract, rclconfig'
# 按快速开始初始化或恢复数据后再启动。
docker compose up -d
```

通过 Dockge 启动本地镜像时，将 stack 的 `.env` 中 `RECOLL_WEBUI_IMAGE` 也改为 `recoll-webui:local`，不要执行 GHCR 拉取。

GitHub Actions 在 PR 和推送到 `master` 时构建镜像并检查运行环境。发布 Web 时，递增仓库根目录 [`WEB_VERSION`](WEB_VERSION) 中的 `X.Y.Z` 版本号。只有推送到 `master` 后版本高于推送前，检查通过才会自动发布到 GHCR，生成版本号、`sha-…` 和 `latest` 三个镜像标签。工作流需要 Packages 写入权限，无需手动打 Git 标签。

[Android 发布](android/README.md#github-ci-与发布)单独判断版本。两端一起发布时将版本号保持一致。GitHub Actions 不部署到 NAS。生产环境可用 `RECOLL_WEBUI_IMAGE` 固定标签或 digest，按需手动升级。

## 开发者运行（原生 Python）

本节供开发、调试使用；生产部署优先采用上面的 Docker 流程。需要 Linux、Python 3 和系统安装的 Recoll Python 扩展，解释器必须能导入系统扩展。可复用已有配置和索引，首次配置见[运维指南](docs/operations.rst)。

```bash
git clone https://github.com/uiharuayako/Novels.db.git
cd Novels.db
python3 -m venv --system-site-packages .venv
. .venv/bin/activate
python -m pip install -r requirements.txt
python -c "from recoll import recoll, rclextract, rclconfig"

export RECOLL_WEBUI_DB_PATH="$HOME/.local/share/recoll-webui/app.sqlite3"
# 仅新建开发账号库时执行；既有账号数据按迁移步骤恢复。
python manage.py init --username admin
python webui-standalone.py -c /path/to/recoll-config
```

数据库应放在源码、静态资源和文库之外的私有持久目录中。打开 [http://127.0.0.1:8080/](http://127.0.0.1:8080/)。`-a` 指定监听地址，`-p` 指定端口，`-t` 指定线程数；完整选项见 `python webui-standalone.py --help`。原生 WSGI、HTTPS 代理及 `SCRIPT_NAME` 子路径配置见[运维指南](docs/operations.rst)和 [systemd 示例](README-systemd.rst)。

## 文档与维护

| 文档 | 内容 |
| --- | --- |
| [文档导航](docs/README.md) | 部署、阅读、开发与维护者参考资料 |
| [Android 使用指南](android/README.md) | 安装、离线格式、墨水屏设置及构建 |
| [运维与功能指南](docs/operations.rst) | 完整安装、配置、格式限制、代理与数据维护 |
| [账号与阅读数据](docs/accounts-and-history.md) | 权限、注册、保留规则、备份与恢复 |
| [systemd 部署](README-systemd.rst) | 长期运行、服务账号与定时清理 |
| [贡献指南](CONTRIBUTING.md) | 开发环境、测试、Issue 与 PR |
| [来源与许可说明](docs/third-party.md) | 上游关系及随附依赖的许可信息 |

升级前备份并停止应用工作进程。账号数据使用 `python manage.py backup /private/backups/recoll-backup.sqlite3` 备份，**签名密钥 `.secret`、注册配置 `.registration.json`、Recoll 配置、索引和原文档需另行备份**。恢复步骤与完整命令见[运维指南](docs/operations.rst)。

## 欢迎参与

欢迎提交 **PR、问题反馈、文档修正、翻译与阅读体验改进**。中文和 English 均可。首次参与可阅读 [贡献指南](CONTRIBUTING.md)，也可在 [GitHub Issues](https://github.com/uiharuayako/Novels.db/issues) 提出问题或讨论改动。

<a href="https://linux.do"><img alt="LINUX DO 社区" src="docs/images/linux-do-badge.svg"></a>

## 致谢

本项目主要基于 **[medoc92/recollwebui](https://framagit.org/medoc92/recollwebui)**，该项目更早源自 [koniu/recoll-webui](https://github.com/koniu/recoll-webui)。感谢 [Recoll](https://www.recoll.org/) 提供全文检索引擎，[Koodo Reader / Kookit](https://github.com/koodo-reader/koodo-reader) 与 [Mozilla PDF.js](https://github.com/mozilla/pdf.js) 提供阅读运行时，以及阅读器设计参考项目。详见[来源与许可说明](docs/third-party.md)。
