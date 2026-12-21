<div align="center">
  <img src="static/novels-db.svg" width="76" height="76" alt="Novels.db logo">
  <h1>Novels.db <sup>ND</sup></h1>
  <p><strong>Host your own novel library and search the full text of every book</strong></p>
  <p><a href="README.md">简体中文</a> · <strong>English</strong></p>
  <p>
    <a href="https://github.com/uiharuayako/Novels.db/releases/latest"><img alt="Download the Android APK" src="https://img.shields.io/github/v/release/uiharuayako/Novels.db?filter=android-v%2A&amp;style=flat-square&amp;label=Android%20APK&amp;logo=android&amp;logoColor=white&amp;color=315b46"></a>
    <a href="https://github.com/uiharuayako/Novels.db/pkgs/container/novels.db"><img alt="GHCR container image" src="https://img.shields.io/badge/Docker-GHCR-315f82?style=flat-square&amp;logo=docker&amp;logoColor=white"></a>
    <a href="https://github.com/uiharuayako/Novels.db/actions/workflows/container.yml"><img alt="Container build status" src="https://img.shields.io/github/actions/workflow/status/uiharuayako/Novels.db/container.yml?branch=master&amp;style=flat-square&amp;label=Container%20CI&amp;logo=githubactions&amp;logoColor=white"></a>
  </p>
  <p><a href="#quick-start">Deploy the server</a> · <a href="#android-app">Android app</a> · <a href="docs/README.md">Documentation</a> · <a href="#contributions-welcome">Contributing</a></p>
</div>

**Novels.db (ND)** turns a folder of novels into a searchable online library. Remember a line of dialogue but can’t recall the title? Search for the line and read the surrounding text in the results. Open the book to start reading, then pick up where you left off from your bookshelf.

Read in your browser or download books in the Android app to read offline.

![Novels.db discovery page with full-text search and daily recommendations](docs/images/discovery.png)

Novels.db builds on [recoll-webui](https://framagit.org/medoc92/recollwebui). You can reuse an existing [Recoll](https://www.recoll.org/) index or create and update one in the web admin interface.

If your administrator enables [Discord sign-in](#discord-oauth2-and-bot-verification-optional), follow the activation instructions in the designated channel. You can link an existing account without losing your reading progress.

## Android app

Install the [signed APK](https://github.com/uiharuayako/Novels.db/releases/latest) on a phone, tablet or E Ink device running Android 8.0 or later. Open **Connect to an instance** (连接实例), enter the full URL of an existing Novels.db instance, such as `https://example.org/library/`, and sign in with your existing account.

- **Discover and Files.** Native search in Discover requires server 0.2.0 or later. Web Discover opens the instance’s recommendations and filters and works with older instances.
- **Save books to your shelf.** Tap a supported book in Today, Discover or More → Files to save the original to your device and open it. TXT and Markdown source files up to 32 MiB support in-app pagination and local progress.
- **History and reading statistics.** Use More → History to reopen local books or repeat searches from your account. Reading analytics shows reading time and opens on this device, books on your shelf, and how many downloads you have opened.
- **Read full screen.** The footer shows your progress. Tap the left margin to go back, or tap the right side or swipe left to go forward. Use Page Up / Page Down or the arrow keys. More → Settings offers volume-key paging and high-contrast E Ink mode.

<p align="center">
  <img src="docs/images/android-today.png" width="248" alt="Daily picks in the Today tab on Android">
  <img src="docs/images/android-search.png" width="248" alt="Full-text search in the Novels.db Android app">
  <img src="docs/images/android-eink.png" width="248" alt="Offline reading with E Ink page controls in the Novels.db Android app">
</p>

Installation, format support and build instructions are in the [Android guide](android/README.md) (中文).

## From search to reading

| Feature | What it provides |
| --- | --- |
| Full-text search | Recoll query syntax, phrases, directory/date filters, match snippets and CSV / JSON export. |
| Daily picks | On the web homepage and the Android Today tab, browse one list of random picks, personal search suggestions and the top books of the past seven days. Filter by source. |
| Personal bookshelf | Save books or folders, switch grid/list views and resume reading. |
| Browser reader | Continuous reading, contents, in-book search, typography controls and focus mode. |
| Single-book downloads | Sign in to download an original file from the file browser, search results or reader toolbar. In folder mode the download applies to the current book only. |
| Accounts and sync | Per-account history, progress and preferences, with explicit choices for conflicting positions. |
| Sharing | Expiring links to books or folders, revocable by the owner. |

### Actual application screenshots

These are real application pages using a disposable Recoll index, isolated accounts and original demo stories. They contain no personal library data. The interface is currently primarily Simplified Chinese, with desktop and mobile layouts.

**Find a line inside a story.** Search results keep snippets, filters and reading actions together.

![Full-text results showing novel titles, highlighted matches and reading actions](docs/images/search.png)

**Keep your next read close.** The bookshelf stores favorites and synced progress.

![Personal bookshelf list with novels, synced progress and resume actions](docs/images/bookshelf.png)

**Open a book and keep reading.** Contents and continuous text share a warm paper reading canvas.

![Novel reader with a chapter outline and continuous text in the sepia theme](docs/images/reader.png)

## How it works

```text
Novel files → Recoll index → Novels.db → Browser / Android
                              └─ SQLite: accounts, bookshelf, history and progress
```

The backend uses Python, Bottle, Waitress and SQLite. Reader assets ship with the repository and require no runtime CDN downloads. All accounts share the operator's configured library while keeping separate personal records. Anyone holding a public share link can read its contents without signing in; configure sharing to match the library's access policy.

Readable formats include TXT, Markdown, HTML, XML, MHTML, EPUB, MOBI, AZW / AZW3, FB2, CHM, DOCX, PDF, CBZ, CBR, CBT and CB7. Layout and positioning support vary by format. CHM requires `7z`. Text search in scanned PDFs requires an OCR text layer. Recoll container `ipath` entries support preview and download. Moved files need to be found again.

The web reader lists up to 40 books around the current selection and loads adjacent pages as you scroll in either direction, including past the first 1,000 books. Opening a TXT file lists books in the same directory. Folder mode includes subdirectories.

HTML, HTM, XHTML and Markdown files of 2 MiB or larger are split into cached sections on first open. The browser loads only the sections near the reading position, retaining formatting, images, the outline, internal links and full-book search. DOCX files of the same size open as chunked text; download the original for its full layout.

## Quick start

**Docker Compose is recommended for production.** The host needs Docker Engine, Compose and the original books. You can mount an existing Recoll configuration and index, or [build the index from the web interface](#manage-the-recoll-index-from-the-web-interface). Native Python instructions are in [Developer setup](#developer-setup-native-python).

The image uses Debian's Recoll and system Python, with the existing `requirements.txt` installed in a `--system-site-packages` virtual environment. It includes `7z` for CHM and LibreOffice Writer for Word previews. The default numeric identity is `1000:1000`. Choose a nonzero UID/GID with read access to mounted files.

### 1. Prepare the Compose project

Run these commands from the repository root on a Linux host with Docker Compose v2. Replace the example paths and numeric user IDs as needed. Keep SQLite state on a local filesystem. The source library is mounted read-only.

```bash
sudo install -d -o "$(id -u)" -g "$(id -g)" -m 755 /srv/novels /srv/novels/library
sudo install -d -o 1000 -g 1000 -m 700 /srv/novels/{config,index,state}
cp -n compose.yaml /srv/novels/
cd /srv/novels
(umask 077 && touch .env)
docker compose config --quiet
```

Put your books in the `library/` folder next to `compose.yaml`. If you already have a collection elsewhere, set `RECOLL_LIBRARY_SOURCE` below to its absolute path on the host. You can leave the files where they are.

For a new library, set `RECOLL_INDEX_MOUNTS_READ_ONLY=false` in `.env`. After signing in, use the container path `/library` in the admin interface to initialize the index. The container stores configuration in `/config` and the index in `/index`.

**Upgrading an existing installation?** Keep your existing Compose file and mounts. Before adopting the new template, set all four source paths and preserve the old absolute container paths with `RECOLL_CONFIG_TARGET`, `RECOLL_LIBRARY_TARGET` and `RECOLL_INDEX_TARGET`. These must match your previous configuration and index to preserve file identity and reading progress.

```dotenv
RECOLL_CONFIG_SOURCE=./config
RECOLL_LIBRARY_SOURCE=./library
RECOLL_INDEX_SOURCE=./index
RECOLL_STATE_SOURCE=./state
RECOLL_WEBUI_UID=1000
RECOLL_WEBUI_GID=1000
RECOLL_WEBUI_BIND=127.0.0.1
RECOLL_WEBUI_PORT=8080
```

### 2. Select an image and start

`compose.yaml` defaults to `ghcr.io/uiharuayako/novels.db:latest`. **Select an image version that has been successfully published and that you can pull.** For a first publication, complete the GHCR publishing workflow first, or [build locally](#local-builds-and-ghcr-ci). Private packages require `docker login ghcr.io`; anonymous pulls require a public package. When using a GHCR version, run:

```bash
docker compose pull
```

Initialize accounts only for a new deployment. For existing account data, use the migration and restore section below and skip `init`:

```bash
docker compose run --rm webui python manage.py init --username admin
docker compose up -d
```

Initialization prompts for a password of 8–128 characters using at least two groups (letters, digits, symbols). On first login, change it and sign in again. Open [http://127.0.0.1:8080/](http://127.0.0.1:8080/). Use a host reverse proxy or SSH tunnel for remote access, or set `RECOLL_WEBUI_BIND` to the host's LAN address for direct LAN access. For an HTTPS reverse proxy, set `RECOLL_WEBUI_TRUSTED_PROXIES` to the actual proxy addresses and `RECOLL_WEBUI_PROXY_SCHEME=https`. To upgrade, back up first, then run `docker compose stop webui`, `docker compose pull` and `docker compose up -d`. Recreating a container preserves the host's `state` directory.

### Manage the Recoll index from the web interface

The Recoll configuration and index mounts are read-only by default. To enable web management, set `RECOLL_INDEX_MOUNTS_READ_ONLY=false` in `.env`, run `docker compose up -d`, and grant the container UID/GID write access to both directories. The source books stay on read-only mounts.

As an administrator, open **Recoll 索引** from the account menu. The page shows the scope and outcome of background jobs.

- **Initialize**. Create empty host directories for `RECOLL_CONFIG_SOURCE` and `RECOLL_INDEX_SOURCE`. With writes enabled, choose **初始化索引** and enter one absolute container library path per line. With an empty configuration, Recoll writes to the dedicated index mount. The default allowed library root is the Compose book mount. To add libraries, mount their directories read-only and set `RECOLL_WEBUI_LIBRARY_ROOTS` to a space-separated list of container roots, quoting any paths containing spaces.
- **Refresh**. Leave the directory fields empty to refresh all configured `topdirs` according to Recoll settings such as `idxnoautopurge`. To rescan specific directories, enter one path per line. You can also prefill the first directory from the file browser. Scoped refreshes remove stale records inside the selected directories. After moving entire directories, the optional cleanup removes stale records under missing directories across the library.
- **Delete**. Confirm to remove the main index data. The source books, Recoll settings, account data and separate indexes are retained. Search is unavailable until an administrator explicitly initializes again. The configuration's existing `dbdir` remains in effect.

### Migration, backup and restore

Rehearse with a disposable destination directory and a separate port while keeping the original service running. At final cutover, stop all source workers and export a fresh snapshot so later bookshelf and progress changes are included. Run the following on the source host as the service's OS account, using its actual database path and Python environment:

```bash
set -eu
SOURCE_DB=/actual/service/path/app.sqlite3
BACKUP_DIR=$(mktemp -d)
.venv/bin/python manage.py --db "$SOURCE_DB" backup "$BACKUP_DIR/app.sqlite3"
install -m 600 "$SOURCE_DB.secret" "$BACKUP_DIR/app.sqlite3.secret"
if [ -f "$SOURCE_DB.registration.json" ]; then
  install -m 600 "$SOURCE_DB.registration.json" "$BACKUP_DIR/app.sqlite3.registration.json"
else
  printf '%s\n' 'The source has no registration settings file; restore with registration closed by default.'
fi
```

Securely transfer the snapshot directory to `state/restore/` on the destination, retaining these filenames. Use `manage.py backup` for the database; do not copy a live SQLite file. Signing keys and registration settings are not included in the database backup.

Run the following in the **destination host's root administration terminal**, using `sudo -i` first on another Linux host. `state/restore` may be a `0700` directory owned by another numeric UID; an ordinary operator's `if [ -f ... ]` cannot reliably detect its files. The example explicitly copies registration settings and fails if they cannot be read. **Only if the source is confirmed to have no such file, omit the second `install` and move any existing target `.registration.json` outside the mount as a backup**, leaving registration closed by default. Before replacing an existing target, back up its database and both companion files, and stop every target worker:

```bash
set -eu
cd /srv/novels
STATE=/srv/novels/state
docker compose stop webui
install -o 1000 -g 1000 -m 600 "$STATE/restore/app.sqlite3.secret" "$STATE/app.sqlite3.secret"
install -o 1000 -g 1000 -m 600 "$STATE/restore/app.sqlite3.registration.json" "$STATE/app.sqlite3.registration.json"
chown -R 1000:1000 "$STATE"
chmod 700 "$STATE" "$STATE/restore"
docker compose run --rm webui python manage.py restore /var/lib/recoll-webui/restore/app.sqlite3 --workers-stopped
docker compose up -d
```

Match UID/GID in the commands to `.env`. Restoration preserves accounts, bookshelf, history and progress, and revokes old sessions, so users must sign in again. Do not run `init` before restoring and generate a replacement key. Mount the existing index unchanged; maintenance stays with the existing external indexing jobs.

To make a container-side backup, write to a new filename in persistent state:

```bash
docker compose exec webui python manage.py backup /var/lib/recoll-webui/backup-before-upgrade.sqlite3
```

Separately save `app.sqlite3.secret` and `app.sqlite3.registration.json` (if present), plus the Recoll configuration, index and original documents.

### Local builds and GHCR CI

Published GHCR images are recommended for production. To build locally, run the build in the source directory and keep the same image selection for subsequent Compose commands:

```bash
docker build -t recoll-webui:local .
export RECOLL_WEBUI_IMAGE=recoll-webui:local
cd /srv/novels
docker compose run --rm webui python -c 'from recoll import recoll, rclextract, rclconfig'
# Initialize or restore data following the quick start before starting.
docker compose up -d
```

GitHub Actions builds the image and checks its runtime on pull requests and pushes to `master`. To release the web app, increase the `X.Y.Z` version in [`WEB_VERSION`](WEB_VERSION) at the repository root. A push to `master` that increases this version publishes the checked image to GHCR with the version, `sha-…` and `latest` tags. The workflow needs Packages write access. No Git tag is required.

[Android releases](android/README.md#github-ci-与发布) use a separate version check. Keep both versions aligned when releasing together. Deploy separately after publishing. Pin a production image tag or digest with `RECOLL_WEBUI_IMAGE` and upgrade when ready.

## Discord OAuth2 and bot verification (optional)

From 1.0.14, members click a bot button once before signing in with Discord. Verified users can create a member account even when password registration is closed. Existing readers should sign in with their password and link Discord on the account page first to keep their library history.

1. Create an app in the [Discord Developer Portal](https://discord.com/developers/applications). Install the bot with Manage Roles, View Channel and Send Messages. Place its role above a dedicated reader role with no administrative permissions. Keep the verification channel visible to new members.
2. Add the exact HTTPS callback below to OAuth2, including any deployment prefix. Use an image with Discord support. Set these variables in the deployment directory’s private `.env` file. The invite URL is optional. Never commit credentials or pass them as build arguments.

```dotenv
DISCORD_ENABLED=true
DISCORD_CLIENT_ID=
DISCORD_CLIENT_SECRET=
DISCORD_BOT_TOKEN=
DISCORD_PUBLIC_KEY=
DISCORD_GUILD_ID=
DISCORD_VERIFY_CHANNEL_ID=
DISCORD_READER_ROLE_ID=
DISCORD_REDIRECT_URI=https://example.org/library/auth/discord/callback
# Optional. Set your server invite URL to show a Join Discord link beside the login button. Leave blank to hide it.
DISCORD_INVITE_URL=
```

3. Run `docker compose up -d`. Set the Interactions Endpoint URL to `https://example.org/library/discord/interactions` using your public domain and prefix. The proxy must preserve the POST body and signature headers. Once Discord validates the endpoint, run `docker compose exec webui python discord_auth.py publish` once. Each run publishes a new message.
4. Test denial before activation, successful login after activation and denial after role removal. Membership is checked at sign-in and every six hours on active sessions. Rejoining requires another click. For a lasting ban disable the account. Android users paste the five-minute single-use code from their browser back into the initiating app.

### Community mode

Pin the bot's activation message in the read-only notification channel. Keep its ID as `DISCORD_NOTICE_MESSAGE_ID` and the channel as `DISCORD_VERIFY_CHANNEL_ID`. Set `DISCORD_CHAT_CHANNEL_ID` to the chat channel and `DISCORD_AGREED_ROLE_ID` to a separate role below the bot. Deny View Channel for everyone in chat and feature discussions, then allow it for the agreement role and the bot. Recreate the service and rerun `python discord_auth.py publish` inside the container to update the pinned message and register guild commands.

Members open the rules and accept them before entering chat. Use `/register` for a new account or `/bind` to link an existing account. The private link expires after ten minutes. Sign in with your library password and authorize the same Discord identity. Relinking revokes affected Discord sessions without merging records. Unlinking restores any original Discord-only account.

## Developer setup (native Python)

Use this section for development and debugging. Production deployments should follow the Docker workflow above. Requirements are Linux, Python 3 and system-installed Recoll Python bindings. The interpreter must be able to import the system extensions. See the [operations guide](docs/operations.rst) for first-time setup.

```bash
git clone https://github.com/uiharuayako/Novels.db.git
cd Novels.db
python3 -m venv --system-site-packages .venv
. .venv/bin/activate
python -m pip install -r requirements.txt
python -c "from recoll import recoll, rclextract, rclconfig"

export RECOLL_WEBUI_DB_PATH="$HOME/.local/share/recoll-webui/app.sqlite3"
# Only for a new development account database; restore existing accounts instead.
python manage.py init --username admin
python webui-standalone.py -c /path/to/recoll-config
```

Keep the database in a private persistent directory outside source, static assets and the library. Open [http://127.0.0.1:8080/](http://127.0.0.1:8080/). Use `-a` for the bind address, `-p` for the port and `-t` for worker threads; run `python webui-standalone.py --help` for all options. Native WSGI, HTTPS proxy and `SCRIPT_NAME` subpath configuration are covered in the [operations guide](docs/operations.rst) and [systemd guide](README-systemd.rst).

## Maintenance and documentation

| Guide | Contents |
| --- | --- |
| [Documentation index](docs/README.md) | Deployment, reader development and maintainer references |
| [Android guide](android/README.md) | Installation, offline formats, E Ink settings and builds (中文) |
| [Operations guide](docs/operations.rst) | Full setup, configuration, format constraints, proxies and maintenance (中文) |
| [Account and reading data](docs/accounts-and-history.md) | Registration, permissions, retention and recovery (中文) |
| [systemd deployment](README-systemd.rst) | Service account, persistent storage and scheduled cleanup (English) |
| [Contributing](CONTRIBUTING.md) | Development setup, tests, issues and pull requests (中文 / English) |
| [Origins and licensing](docs/third-party.md) | Upstream projects and bundled dependency notices (中文 / English) |

Run maintenance as the service's OS account with the same database path:

```bash
python manage.py create-user reader --display-name Reader
python manage.py reset-password admin --enable --admin
python manage.py cleanup
python manage.py backup /private/backups/recoll-backup.sqlite3
```

The backup destination must not already exist. Back up the signing key `.secret` and registration settings `.registration.json` separately, together with your Recoll configuration, index and original documents. Before restoration, stop **all** standalone / WSGI workers:

```bash
python manage.py restore /private/backups/recoll-backup.sqlite3 --workers-stopped
```

Back up and stop workers before an upgrade. Registration is closed by default and can be managed by an administrator; no email address is required. Search history, recent reading and progress sync can be controlled separately. Bookshelf records protect their associated progress from normal retention cleanup. See the linked guides for retention periods and access rules.

## Contributions welcome

PRs, bug reports, documentation fixes, translations and reader improvements are welcome. You can participate in English or Chinese, including for your first contribution. Start with the [contribution guide](CONTRIBUTING.md) or discuss larger changes in [GitHub Issues](https://github.com/uiharuayako/Novels.db/issues).

<a href="https://linux.do"><img alt="LINUX DO community" src="docs/images/linux-do-badge.svg"></a>

## Acknowledgments

This project is based primarily on **[medoc92/recollwebui](https://framagit.org/medoc92/recollwebui)**, which originated from [koniu/recoll-webui](https://github.com/koniu/recoll-webui). Thanks to [Recoll](https://www.recoll.org/) for the search engine, [Koodo Reader / Kookit](https://github.com/koodo-reader/koodo-reader) and [Mozilla PDF.js](https://github.com/mozilla/pdf.js) for reader runtimes, and the reader projects referenced in our design notes. See [origins and licensing](docs/third-party.md).
