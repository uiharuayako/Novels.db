import { effect, host, Image, Keyboard, mount, nativeComponent, Scroll, signal, Text, View } from "nsh";
import { Button, Input, Select } from "nsh/base";
import type { ImageAsset, JSX, ScrollRef, ViewStyle } from "nsh";

import mark from "./assets/novels.svg";
import todayIcon from "./assets/today.svg";
import hills from "./assets/hills.svg";
import discoverIcon from "./assets/discover.svg";
import searchIcon from "./assets/search.svg";
import filesIcon from "./assets/files.svg";
import filterIcon from "./assets/filter.svg";
import leaderboardIcon from "./assets/leaderboard.svg";
import shelfIcon from "./assets/shelf.svg";
import historyIcon from "./assets/history.svg";
import analysisIcon from "./assets/analysis.svg";
import onlineIcon from "./assets/online.svg";
import accountIcon from "./assets/account.svg";
import moreIcon from "./assets/more.svg";

type Tab = "today" | "discover" | "leaderboard" | "shelf" | "more";
type TodayBook = {
  document: string; title: string; folder: string; format: string; query: string; primary: string;
  random: number; search: number; leaderboard: number; reads: number;
};
type MorePage = "files" | "history" | "search_history" | "analysis" | "settings";
type Book = { id: string; name: string; opened: number; reads: number };
type ShelfPreview = { kind: "group" | "book"; title: string; format: string };
type ShelfGroupEntry = {
  kind: "group";
  id: string;
  name: string;
  pinned: boolean;
  itemCount: number;
  subgroupCount: number;
  previews: ShelfPreview[];
};
type ShelfBookEntry = {
  kind: "book";
  key: string;
  openBookId: string;
  downloaded: boolean;
  title: string;
  folderName: string;
  lastFileName: string;
  format: string;
  bookCount: number;
  progress: number;
  opened: number;
  pinned: boolean;
};
type ShelfEntry = ShelfGroupEntry | ShelfBookEntry;
type SearchHit = {
  key: string; title: string; format: string; folder: string; modified: string;
  author: string; snippet: string; document: string; preview: string;
};
type SearchFilters = {
  dir?: string; after?: string; before?: string; sort?: string; ascending?: string;
  stem?: string; collapsedups?: string; perpage?: string;
};
type SearchRequest = SearchFilters & { query: string };
type PastSearch = { id: string; params: SearchRequest; time: number; total: number };
type SearchHistoryPage = { items: PastSearch[]; enabled: boolean; cursor: string };
type SearchOptions = {
  dirs: string[]; defaultSort: string; pageSize: number; locked: boolean; stem: boolean; collapsedups: boolean;
};
type Crumb = { name: string; path: string };
type ShelfCrumb = { id: string; name: string };
type FileEntry = { name: string; path: string; kind: "directory" | "file"; format: string; supported: boolean; unavailable: string };
type State = {
  screen: Tab | MorePage | "web" | "text";
  tab: Tab;
  address: string;
  appVersion: string;
  checkingUpdates: boolean;
  updateNotice: string;
  ink: boolean;
  volumePageKeys: boolean;
  switching: boolean;
  loginRequired: boolean;
  opening: string;
  readingOnline: boolean;
  shelfGroupId?: string;
  shelfGroupName?: string;
  shelfCrumbs?: ShelfCrumb[];
  shelfSort?: "recent" | "name";
  shelfEntries?: ShelfEntry[];
  shelfTotalBooks?: number;
  history?: Book[];
  readingTotal?: number;
  readingSeconds?: number;
  downloadTotal?: number;
  openedDownloads?: number;
  shelfFolders?: number;
  localShelfOnly?: boolean;
  shelfError?: boolean;
  shelfLoading?: boolean;
  shelfNotice?: string;
  today?: { canChangeRandom: boolean; readerCount?: number; date: string; items: TodayBook[]; notice: string };
  todayError?: string;
  searchParams?: SearchFilters & { query?: string };
  searchItems?: SearchHit[];
  searchLoading?: boolean;
  searchError?: string;
  searchPage?: number;
  searchPageSize?: number;
  searchTotal?: number;
  searchNext?: number;
  directoryTitle?: string;
  directoryPath?: string;
  directoryCrumbs?: Crumb[];
  directoryItems?: FileEntry[];
  directoryLoading?: boolean;
  directoryError?: string;
  directoryMore?: boolean;
};

const color = {
  paper: "#f6f5f0", chrome: "#fffefa", text: "#263b31", accent: "#315b46",
  muted: "#606e64", disabled: "#707b71", selected: "#eaf0e7", pressed: "#dce7d9",
  border: "#cfd8ca", panel: "#eeefe6", onAccent: "#ffffff", error: "#96281e",
};

const ink: typeof color = {
  paper: "#ffffff", chrome: "#ffffff", text: "#000000", accent: "#000000",
  muted: "#000000", disabled: "#595959", selected: "#e2e2e2", pressed: "#d4d4d4",
  border: "#000000", panel: "#ffffff", onAccent: "#ffffff", error: "#000000",
};

const tabs = [
  { name: "today", title: "Today", icon: todayIcon },
  { name: "discover", title: "发现", icon: discoverIcon },
  { name: "leaderboard", title: "排行榜", icon: leaderboardIcon },
  { name: "shelf", title: "书架", icon: shelfIcon },
  { name: "more", title: "更多", icon: moreIcon },
] as const;

const pageColumn = { width: "100%", maxWidth: 640, paddingHorizontal: 24, paddingVertical: 28 } satisfies ViewStyle;
const Document = nativeComponent("novels.document", { props: [], events: [] });

type Theme = typeof color;
type ActionProps = {
  label: string;
  theme: Theme;
  onPress: () => void;
  primary?: boolean;
  disabled?: boolean;
  fill?: boolean;
  minWidth?: number;
};

function Action(props: ActionProps) {
  return (
    <Button
      accessibilityLabel={props.label}
      onPress={props.onPress}
      disabled={props.disabled}
      activeStyle={{ backgroundColor: props.theme.pressed }}
      style={{
        flex: props.fill ? 1 : undefined, minWidth: props.minWidth, minHeight: 48,
        paddingHorizontal: 12, paddingVertical: 7, alignItems: "center", justifyContent: "center",
        borderRadius: 8, borderWidth: 1, borderColor: props.theme.border,
        backgroundColor: props.primary && !props.disabled ? props.theme.accent : props.theme.chrome,
      }}
    >
      <Text style={{
        fontSize: 14, textAlign: "center", fontWeight: props.primary ? "700" : "500",
        color: props.disabled ? props.theme.disabled : props.primary ? props.theme.onAccent : props.theme.text,
      }}>{props.label}</Text>
    </Button>
  );
}

function Welcome(props: { theme: Theme; ink: boolean; connect: () => void }) {
  return (
    <Scroll style={{ flex: 1 }} contentStyle={{ flexGrow: 1, justifyContent: "center", alignItems: "center" }}>
      <View style={{ ...pageColumn, alignItems: "center", gap: 16 }}>
        <Image src={mark} style={{ width: 72, height: 72, filter: props.ink ? "grayscale(1)" : undefined }} />
        <Text role="header" style={{ fontSize: 32, fontWeight: "700", color: props.theme.text }}>Novels.db</Text>
        <Text style={{ fontSize: 15, color: props.theme.muted, textAlign: "center", marginBottom: 10 }}>
          连接你的私人书库，随时搜索与阅读。
        </Text>
        <Action label="连接实例" primary minWidth={200} theme={props.theme} onPress={props.connect} />
      </View>
    </Scroll>
  );
}

function Heading(props: { theme: Theme; children: string }) {
  return <Text role="header" style={{ fontSize: 28, fontWeight: "700", color: props.theme.text }}>{props.children}</Text>;
}

function Page(props: { children: JSX.Element }) {
  return (
    <Scroll style={{ flex: 1 }} contentStyle={{ alignItems: "center" }}
      keyboardShouldPersistTaps="handled" keyboardDismissMode="on-drag">
      <View style={{ ...pageColumn, gap: 12 }}>{props.children}</View>
    </Scroll>
  );
}

function TextNotice(props: { theme: Theme; children: string; error?: boolean }) {
  return <Text role={props.error ? "alert" : undefined} style={{
    fontSize: 14, lineHeight: 22, color: props.error ? props.theme.error : props.theme.muted,
  }}>{props.children}</Text>;
}

type EntryProps = {
  theme: Theme; title: string; detail?: string; onPress: () => void; disabled?: boolean;
  icon?: ImageAsset;
};

function Row(props: EntryProps & { roleLabel?: string }) {
  return (
    <Button accessibilityLabel={props.roleLabel ?? props.title} onPress={props.onPress} disabled={props.disabled}
      activeStyle={{ backgroundColor: props.theme.pressed }}
      style={{
        flexDirection: "row", alignItems: "center", gap: 12, minHeight: 52, paddingHorizontal: 13,
        paddingVertical: 10, borderRadius: 8, backgroundColor: props.theme.chrome, flexShrink: 1,
      }}>
      <If when={props.icon}>
        {(icon) => <Image src={icon()} style={{ width: 22, height: 22, tintColor: props.theme.accent }} />}
      </If>
      <View style={{ flex: 1, minWidth: 0, gap: 4 }}>
        <Text style={{ fontSize: 15, fontWeight: "600", numberOfLines: 2, color: props.theme.text }}>{props.title}</Text>
        <If when={props.detail}>
          <Text style={{ fontSize: 13, lineHeight: 19, numberOfLines: 3, color: props.theme.muted }}>{props.detail}</Text>
        </If>
      </View>
    </Button>
  );
}

function Entry(props: EntryProps) {
  return (
    <View style={{ borderWidth: 1, borderRadius: 9, borderColor: props.theme.border }}>
      <Row theme={props.theme} icon={props.icon} title={props.title} detail={props.detail} onPress={props.onPress} disabled={props.disabled} />
    </View>
  );
}

const searchSorts = [
  { value: "relevancyrating", title: "相关程度" }, { value: "mtime", title: "修改时间" },
  { value: "url", title: "文件路径" }, { value: "filename", title: "文件名" },
  { value: "fbytes", title: "文件大小" }, { value: "author", title: "作者" },
];

function SearchLink(props: { theme: Theme; label: string; press: () => void; disabled?: boolean }) {
  return (
    <Button accessibilityLabel={props.label} onPress={props.press} disabled={props.disabled}
      activeStyle={{ backgroundColor: props.theme.pressed }}
      style={{ minHeight: 44, paddingHorizontal: 5, justifyContent: "center", borderRadius: 7 }}>
      <Text style={{ fontSize: 13, fontWeight: "600", color: props.disabled ? props.theme.disabled : props.theme.accent }}>
        {props.label}
      </Text>
    </Button>
  );
}

function SearchSelect(props: {
  theme: Theme; label: string; items: { value: string; title: string }[];
  value: string; change: (value: string) => void; searchable?: boolean;
}) {
  return (
    <Select items={props.items} value={props.value} onChange={({ value }) => props.change(value ?? "")}
      accessibilityLabel={props.label} searchable={props.searchable} searchPlaceholder="输入文件夹名"
      searchAccessibilityLabel="查找文件夹" popupStyle={{ backgroundColor: props.theme.chrome, padding: 12,
        borderTopLeftRadius: 16, borderTopRightRadius: 16 }}
      backdropStyle={{ backgroundColor: props.theme === ink ? "#00000044" : "#15271f66" }}
      itemClass={props.theme === ink
        ? "rounded-lg selected:font-bold selected:underline"
        : "rounded-lg selected:bg-[#eaf0e7] selected:font-semibold"}
      itemStyle={{ minHeight: 48, padding: 12, color: props.theme.text, fontSize: 16 }}
      searchStyle={{ minHeight: 48, padding: 10, color: props.theme.text, placeholderColor: props.theme.muted, fontSize: 15 }}
      empty={<TextNotice theme={props.theme}>没有匹配的文件夹</TextNotice>}
      trigger={
        <View style={{
          minHeight: 46, flexDirection: "row", alignItems: "center", gap: 3, paddingHorizontal: 7,
          borderColor: props.theme.border, borderWidth: 1, backgroundColor: props.theme.chrome, borderRadius: 8,
        }}>
          <Text style={{ flex: 1, fontSize: 14, numberOfLines: 1, color: props.theme.text }}>
            {props.items.find((item) => item.value === props.value)?.title ?? props.value}
          </Text>
          <Text style={{ color: props.theme.accent, fontSize: 10 }}>▼</Text>
        </View>
      } />
  );
}

function SearchFields(props: {
  theme: Theme; filters: SearchFilters; options: SearchOptions; change: (filters: SearchFilters) => void;
  submit: () => void; settings: () => void; loading: boolean;
}) {
  const update = (patch: SearchFilters) => props.change({ ...props.filters, ...patch });
  const label = { fontSize: 13, color: props.theme.muted };
  const dateStyle = {
    flex: 1, minWidth: 0, minHeight: 46, fontSize: 14, paddingHorizontal: 10, borderRadius: 8, borderWidth: 1,
    color: props.theme.text, borderColor: props.theme.border, placeholderColor: props.theme.muted,
  };
  const folders = [{ value: "", title: "全部文件夹" }, ...props.options.dirs.map((dir) => ({ value: dir, title: dir }))];
  const sizes = [...[5, 10, 15].filter((size) => size < props.options.pageSize), props.options.pageSize]
    .map((size) => ({ value: String(size), title: size + " 条" }));
  const checked = (key: "stem" | "collapsedups") => props.filters[key] ? props.filters[key] === "1" : props.options[key];
  const toggle = (key: "stem" | "collapsedups") =>
    update({ [key]: checked(key) !== props.options[key] ? "" : checked(key) ? "0" : "1" });
  return (
    <View style={{ gap: 9, paddingHorizontal: 13, paddingBottom: 14 }}>
      <Text style={label}>所在文件夹</Text>
      <SearchSelect theme={props.theme} label="所在文件夹" items={folders} searchable
        value={props.filters.dir ?? ""} change={(dir) => update({ dir })} />
      <Text style={label}>修改日期 · 年 / 年-月 / 年-月-日</Text>
      <View style={{ flexDirection: "row", gap: 8, alignItems: "center" }}>
        <Input accessibilityLabel="起始日期" placeholder="起始日期" value={props.filters.after ?? ""}
          onChange={({ value }) => update({ after: value.trim() })} maxLength={10} style={dateStyle} />
        <Text style={label}>至</Text>
        <Input accessibilityLabel="截止日期" placeholder="截止日期" value={props.filters.before ?? ""}
          onChange={({ value }) => update({ before: value.trim() })} maxLength={10} style={dateStyle} />
      </View>
      <View style={{ flexDirection: "row", gap: 8 }}>
        <View style={{ flex: 1.3, minWidth: 0, gap: 7 }}>
          <Text style={label}>排序方式</Text>
          <SearchSelect theme={props.theme} label="排序方式" items={searchSorts}
            value={props.filters.sort || props.options.defaultSort}
            change={(sort) => update({ sort: sort === props.options.defaultSort ? "" : sort })} />
        </View>
        <View style={{ flex: 1, minWidth: 0, gap: 7 }}>
          <Text style={label}>顺序</Text>
          <SearchSelect theme={props.theme} label="排列顺序" items={[{ value: "", title: "降序" }, { value: "1", title: "升序" }]}
            value={props.filters.ascending ?? ""} change={(ascending) => update({ ascending })} />
        </View>
        <If when={!props.options.locked && sizes.length > 1}>
          <View style={{ flex: 1, minWidth: 0, gap: 7 }}>
            <Text style={label}>每页</Text>
            <SearchSelect theme={props.theme} label="每页结果数" items={sizes}
              value={props.filters.perpage || String(props.options.pageSize)}
              change={(value) => update({ perpage: value === String(props.options.pageSize) ? "" : value })} />
          </View>
        </If>
      </View>
      <If when={!props.options.locked}>
        <View style={{ flexDirection: "row", gap: 8 }}>
          <View style={{ flex: 1 }}>
            <PreferenceToggle theme={props.theme} label="词形匹配" checked={checked("stem")} toggle={() => toggle("stem")} />
          </View>
          <View style={{ flex: 1 }}>
            <PreferenceToggle theme={props.theme} label="合并重复" checked={checked("collapsedups")} toggle={() => toggle("collapsedups")} />
          </View>
        </View>
      </If>
      <View style={{ flexDirection: "row", gap: 8, alignItems: "center" }}>
        <If when={!props.options.locked}>
          <SearchLink theme={props.theme} label="搜索设置" press={props.settings} />
        </If>
        <Action theme={props.theme} label="重置" onPress={() => props.change({})} />
        <Action theme={props.theme} label="应用并搜索" onPress={props.submit} primary fill disabled={props.loading} />
      </View>
    </View>
  );
}

function SearchResult(props: {
  theme: Theme; item: SearchHit; number: number; term: string; ink: boolean; busy: boolean; open: () => void;
}) {
  const expanded = signal(false);
  const excerpt = () => Array.from(props.item.snippet.replace(/\s+/g, " ").trim());
  const expandable = () => excerpt().length > 200;
  const preview = () => {
    const chars = excerpt();
    return !expanded() && chars.length > 200 ? chars.slice(0, 200).join("") + "…" : chars.join("");
  };
  const canOpen = () => !!(props.item.document || props.item.preview);
  const meta = () => ({ fontSize: 11, lineHeight: 15, color: props.theme.muted });
  return (
    <View style={{ backgroundColor: props.theme.chrome, borderWidth: 1, borderColor: props.theme.border, borderRadius: 11 }}>
      <Button accessibilityLabel={props.item.title} onPress={props.open} disabled={props.busy || !canOpen()}
        activeStyle={{ backgroundColor: props.theme.pressed }}
        style={{ paddingHorizontal: 10, paddingTop: 3, paddingBottom: 8, borderRadius: 11 }}>
        <View style={{ minHeight: 44, justifyContent: "center", gap: 2, paddingRight: expandable() ? 66 : 0 }}>
          <View style={{ flexDirection: "row", alignItems: "center", gap: 6 }}>
            <View style={{ backgroundColor: props.theme.selected, borderRadius: 4, paddingHorizontal: 5, paddingVertical: 2 }}>
              <Text style={{ fontSize: 10, fontWeight: "700", color: props.theme.accent }}>
                {props.item.format.toUpperCase() || "文档"}
              </Text>
            </View>
            <Text style={{ flex: 1, minWidth: 0, fontSize: 15, lineHeight: 20, fontWeight: "700", color: props.theme.text,
              numberOfLines: expandable() && !expanded() ? 1 : undefined }}>{props.item.title}</Text>
          </View>
          <View style={{ flexDirection: "row", alignItems: "center", gap: 7 }}>
            <If when={props.number > 0}>
              <Text style={{ ...meta(), fontWeight: "600" }}>{"#" + props.number}</Text>
            </If>
            <Text style={{ ...meta(), flex: 1, minWidth: 0, numberOfLines: 1 }}>
              {props.item.author}
            </Text>
            <If when={!!props.item.modified}>
              <Text style={meta()}>{props.item.modified}</Text>
            </If>
            <Text style={{ ...meta(), color: canOpen() ? props.theme.accent : props.theme.disabled, fontWeight: "600" }}>
              {canOpen() ? (props.item.preview ? "在线预览 ↗" : "点击阅读") : "暂不支持阅读"}
            </Text>
          </View>
        </View>
        <If when={!!props.item.folder}>
          <Text style={meta()}>{"路径：" + props.item.folder}</Text>
        </If>
        <If when={excerpt().length > 0}>
          <Text style={{ fontSize: 12, lineHeight: 17, color: props.theme.text }}>
            {props.term && preview().includes(props.term)
              ? preview().split(props.term).map((part, index) => (
                <Text>{index > 0 ? <Text style={{
                  fontWeight: "700", color: props.ink ? props.theme.text : "#784812",
                  backgroundColor: props.ink ? props.theme.selected : "#f6e7cd",
                }}>{props.term}</Text> : ""}{part}</Text>
              )) : preview()}
          </Text>
        </If>
      </Button>
      <If when={expandable()}>
        <Button accessibilityLabel={expanded() ? "收起摘要" : "展开摘要"} expanded={expanded()}
          onPress={() => expanded.set(!expanded())} activeStyle={{ opacity: 0.7 }}
          style={{ position: "absolute", top: 3, right: 5, minHeight: 44, width: 68,
            alignItems: "center", justifyContent: "center" }}>
          <View style={{ backgroundColor: props.theme.selected, borderRadius: 6, paddingHorizontal: 6, paddingVertical: 5 }}>
            <Text style={{ fontSize: 12, fontWeight: "600", color: props.theme.accent }}>
              {expanded() ? "收起摘要" : "展开摘要"}
            </Text>
          </View>
        </Button>
      </If>
    </View>
  );
}

function SearchPager(props: { theme: Theme; state: State; page: (page: number) => void }) {
  const current = () => props.state.searchPage ?? 1;
  const pages = () => props.state.searchPageSize ? Math.ceil((props.state.searchTotal ?? 0) / props.state.searchPageSize) : 0;
  const first = () => current() <= 1 || props.state.searchLoading;
  const last = () => !props.state.searchNext || props.state.searchLoading;
  const target = signal<string | null>(null);
  const valid = () => Number(target()) >= 1 && Number(target()) <= pages() && Number.isInteger(Number(target()));
  const jump = () => {
    if (!valid()) return;
    const page = Number(target());
    target.set(null);
    props.page(page);
  };
  return (
    <View style={{ backgroundColor: props.theme.chrome, borderTopWidth: 1, borderTopColor: props.theme.border, alignItems: "center" }}>
      <View style={{ width: "100%", maxWidth: 520, flexDirection: "row", alignItems: "center", paddingHorizontal: 10 }}>
        <If when={target() !== null} else={
          <View style={{ flex: 1, flexDirection: "row", alignItems: "center" }}>
            <SearchLink theme={props.theme} label="首页" disabled={first()} press={() => props.page(1)} />
            <SearchLink theme={props.theme} label="上一页" disabled={first()} press={() => props.page(current() - 1)} />
            <Button accessibilityLabel={pages() ? "第 " + current() + " 页，共 " + pages() + " 页，跳转页码" : "第 " + current() + " 页"}
              style={{ flex: 1, alignItems: "center", justifyContent: "center", minHeight: 44 }}
              disabled={!pages() || props.state.searchLoading} onPress={() => target.set(String(current()))}>
              <View style={{ backgroundColor: props.theme.selected, paddingHorizontal: 10, paddingVertical: 6, borderRadius: 8 }}>
                <Text accessibilityLiveRegion="polite" style={{ fontSize: 14, color: props.theme.accent, fontWeight: "700" }}>
                  {pages() ? current() + " / " + pages() + " ▾" : "第 " + current() + " 页"}
                </Text>
              </View>
            </Button>
            <SearchLink theme={props.theme} label="下一页" disabled={last()} press={() => props.page(current() + 1)} />
            <If when={pages() > 0}>
              <SearchLink theme={props.theme} label="末页" disabled={last()} press={() => props.page(pages())} />
            </If>
          </View>
        }>
          <View style={{ flex: 1, flexDirection: "row", alignItems: "center", gap: 10 }}>
            <SearchLink theme={props.theme} label="取消" press={() => { Keyboard.dismiss(); target.set(null); }} />
            <Input accessibilityLabel="跳转页码" keyboardType="number-pad" autoFocus selectTextOnFocus
              value={target() ?? ""} onChange={({ value }) => target.set(value)} onSubmit={jump}
              style={{ flex: 1, minWidth: 0, minHeight: 44, borderRadius: 8, borderWidth: 1, borderColor: props.theme.border,
                fontSize: 16, textAlign: "center", color: props.theme.text }} />
            <Text style={{ fontSize: 14, color: props.theme.muted }}>{"共 " + pages() + " 页"}</Text>
            <SearchLink theme={props.theme} label="跳转" disabled={!valid()} press={jump} />
          </View>
        </If>
      </View>
    </View>
  );
}

const todayFilters = [
  { key: "all", label: "全部", empty: "文库中还没有可推荐的书。" },
  { key: "random", label: "随机推荐", empty: "今天暂无随机推荐。" },
  { key: "search", label: "搜索推荐", empty: "到「发现」搜索感兴趣的内容，这里会出现相关书目。" },
  { key: "leaderboard", label: "七日榜", empty: "最近七天还没有上榜的书。" },
] as const;

type TodayFilter = (typeof todayFilters)[number];

function TodayCard(props: { theme: Theme; ink: boolean; book: TodayBook; filter: TodayFilter; open: () => void; busy: boolean }) {
  const cover = () => props.ink ? "#303030" : props.book.primary === "leaderboard" ? "#975942" :
    props.book.primary === "search" ? "#46647c" : "#3e6655";
  const sources = () => [
    props.book.random && "随机推荐",
    props.book.search && "搜索推荐",
    props.book.leaderboard && ("七日榜 #" + props.book.leaderboard),
  ].filter(Boolean).join(" · ");
  const context = () => props.book.leaderboard && props.filter.key !== "search" ? props.book.reads + " 次阅读" :
    props.book.search ? (props.book.query ? "“" + props.book.query + "”" : "手动加入") : "";
  return (
    <Button accessibilityLabel={props.book.title + "，" + sources()} onPress={props.open} disabled={props.busy}
      activeStyle={{ backgroundColor: props.theme.pressed }}
      style={{ flexDirection: "row", alignItems: "center", gap: 13, padding: 13, borderWidth: 1,
        borderColor: props.theme.border, backgroundColor: props.theme.chrome, borderRadius: 12 }}>
      <View style={{ width: 52, height: 72, backgroundColor: cover(), borderRadius: 4, overflow: "hidden",
        alignItems: "center", justifyContent: "space-between", paddingTop: 10 }}>
        <Text style={{ color: props.theme.onAccent, fontSize: 10, fontWeight: "700" }}>
          {props.book.format.toUpperCase() || "DOC"}
        </Text>
        <Image src={hills} style={{ width: 52, height: 42, filter: props.ink ? "grayscale(1)" : undefined }} />
        <View style={{ position: "absolute", top: 0, left: 4, bottom: 0, width: 1, backgroundColor: "#ffffff55" }} />
      </View>
      <View style={{ flex: 1, minWidth: 0, gap: 4 }}>
        <Text style={{ fontWeight: "600", fontSize: 12, color: cover() }}>{sources()}</Text>
        <Text style={{ fontSize: 16, fontWeight: "700", color: props.theme.text, numberOfLines: 2, lineHeight: 22 }}>
          {props.book.title || "未命名文档"}
        </Text>
        <Text style={{ color: props.theme.muted, fontSize: 12, numberOfLines: 1 }}>
          {[props.book.folder, context()].filter(Boolean).join("  ·  ")}
        </Text>
      </View>
      <Text style={{ fontSize: 20, color: props.theme.muted }}>›</Text>
    </Button>
  );
}

function Today(props: {
  nextRandom: () => void;
  theme: Theme; state: State; refresh: () => void; signIn: () => void; online: () => void;
  filter: TodayFilter; select: (filter: TodayFilter) => void;
  discover: () => void; open: (id: string) => void;
}) {
  const books = () => props.state.today?.items ?? [];
  const visible = () => {
    const key = props.filter.key;
    return key === "all" ? books() : books().filter((book) => book[key]).sort((a, b) => a[key] - b[key]);
  };
  return (
    <Scroll style={{ flex: 1 }} contentStyle={{ alignItems: "center" }}>
      <View style={{ width: "100%", maxWidth: 680, padding: 14, gap: 10 }}>
        <View style={{ flexDirection: "row", alignItems: "center", gap: 12, paddingHorizontal: 3 }}>
          <Heading theme={props.theme}>Today</Heading>
          <Text style={{ flex: 1, fontSize: 13, color: props.theme.muted }}>{props.state.today?.date ?? ""}</Text>
          <If when={props.filter.key === "random" && props.state.today?.canChangeRandom}>
            <SearchLink theme={props.theme} label="换一批" press={props.nextRandom} disabled={false} />
          </If>
          <SearchLink theme={props.theme} label="刷新" press={props.refresh}
            disabled={!props.state.today && !props.state.todayError} />
        </View>
        <If when={props.state.today?.readerCount != null}>
          <Text style={{ fontSize: 13, color: props.theme.muted }}>今日已有 {props.state.today?.readerCount} 人阅读</Text>
        </If>
        <If when={props.state.todayError}>
          <TextNotice theme={props.theme} error={!props.state.loginRequired}>{props.state.todayError!}</TextNotice>
          <If when={props.state.loginRequired} else={
            <View style={{ flexDirection: "row", gap: 8 }}>
              <Action theme={props.theme} primary label="重试" fill onPress={props.refresh} />
              <Action theme={props.theme} label="网页发现" fill onPress={props.online} />
            </View>
          }>
            <Action theme={props.theme} primary label="登录实例" onPress={props.signIn} />
          </If>
        </If>
        <If when={!props.state.today && !props.state.todayError}>
          <TextNotice theme={props.theme}>正在加载每日推荐…</TextNotice>
        </If>
        <If when={props.state.today}>
          <View style={{
            flexDirection: "row", backgroundColor: props.theme.panel, padding: 3, borderRadius: 11,
            borderWidth: 1, borderColor: props.theme.border,
          }}>
            {todayFilters.map((option) => (
              <Button accessibilityLabel={option.label} onPress={() => props.select(option)}
                selected={option.key === props.filter.key} selectedStyle={{ backgroundColor: props.theme.accent }}
                style={{ flex: 1, minHeight: 44, borderRadius: 8, alignItems: "center", justifyContent: "center" }}>
                <Text style={{ fontSize: 13, fontWeight: "600",
                  color: option.key === props.filter.key ? props.theme.onAccent : props.theme.muted }}>
                  {option.label + (option.key === "all" ? " " + books().length : "")}
                </Text>
              </Button>
            ))}
          </View>
          <If when={props.state.today?.notice}>
            <TextNotice theme={props.theme} error>{props.state.today!.notice}</TextNotice>
          </If>
          <If when={!visible().length && (props.filter.key !== "all" || !props.state.today?.notice)}>
            <TextNotice theme={props.theme}>{props.filter.empty}</TextNotice>
            <Action label="前往发现" theme={props.theme} onPress={props.discover} />
          </If>
          <Each of={visible()} key={(book) => book.document}>
            {(book) => <TodayCard book={book()} theme={props.theme} ink={props.state.ink} filter={props.filter}
              busy={!!props.state.opening} open={() => props.open(book().document)} />}
          </Each>
        </If>
      </View>
    </Scroll>
  );
}

function extractFilters(params?: SearchFilters & { query?: string }): SearchFilters {
  if (!params) return {};
  const { query: _query, ...rest } = params;
  return rest;
}

function Discover(props: {
  theme: Theme; state: State; query: string; setQuery: (text: string) => void;
  search: (params: SearchRequest) => void; page: (page: number) => void;
  signIn: () => void; online: () => void; settings: () => void; open: (id: string) => void;
}) {
  let scroll: ScrollRef;
  const filters = signal<SearchFilters>(extractFilters(props.state.searchParams));
  const filterError = signal("");
  let lastHostParamsKey = JSON.stringify(props.state.searchParams ?? {});
  effect(() => {
    const next = props.state.searchParams ?? {};
    const nextKey = JSON.stringify(next);
    if (nextKey !== lastHostParamsKey) {
      lastHostParamsKey = nextKey;
      filters.set(extractFilters(next));
      filterError.set("");
    }
  });
  const options = signal<SearchOptions | undefined>(undefined);
  const panel = signal<"filters" | "help" | "">("");
  const loadingOptions = signal(false);
  const optionsError = signal("");
  const count = () => Object.values(filters()).filter(Boolean).length;
  const items = () => props.state.searchLoading ? [] : props.state.searchItems ?? [];
  const number = (index: number) => props.state.searchPageSize
    ? ((props.state.searchPage ?? 1) - 1) * props.state.searchPageSize + index + 1 : 0;
  const toTop = () => {
    Keyboard.dismiss();
    panel.set("");
    scroll.scrollTo({ y: 0, animated: false });
  };
  const submit = () => {
    if (props.state.searchLoading) return;
    const { dir, after, before } = filters();
    const trimmed = props.query.trim();
    const missing = !trimmed && !dir && !after && !before;
    if (missing || [after, before].some((date) => date && !/^\d{4}(-\d{2}){0,2}$/.test(date))) {
      panel.set("filters");
      filterError.set(missing ? "请输入关键词，或选择文件夹/修改日期。" : "日期请填写年份、年-月或年-月-日，例如 2025-03。");
      void loadOptions();
      return;
    }
    filterError.set("");
    toTop();
    props.search({ ...filters(), query: trimmed });
  };
  const loadOptions = async () => {
    if (loadingOptions() || options()) return;
    loadingOptions.set(true);
    optionsError.set("");
    try {
      options.set(await host.call<SearchOptions>("novels.searchOptions"));
    } catch (error) {
      optionsError.set(error instanceof Error ? error.message : "无法获取筛选条件。");
    } finally {
      loadingOptions.set(false);
    }
  };
  const openFilters = () => {
    Keyboard.dismiss();
    const next = panel() === "filters" ? "" : "filters";
    panel.set(next);
    if (next === "filters") void loadOptions();
  };
  const reset = () => {
    toTop();
    filters.set({});
    filterError.set("");
    props.setQuery("");
    props.search({ query: "" });
  };
  return (
    <View style={{ flex: 1 }}>
      <Scroll ref={(node) => { scroll = node; }} style={{ flex: 1 }} contentStyle={{ alignItems: "center" }}
        keyboardShouldPersistTaps="handled" keyboardDismissMode="on-drag">
        <View style={{ width: "100%", maxWidth: 680, paddingHorizontal: 10, paddingVertical: 6, gap: 8 }}>
          <If when={!props.state.searchPage}>
            <Text role="header" style={{ fontSize: 21, fontWeight: "700", color: props.theme.text, padding: 6 }}>搜索文库</Text>
          </If>
          <View style={{ backgroundColor: props.theme.chrome, borderWidth: 1, borderColor: props.theme.border, borderRadius: 11 }}>
            <View style={{ flexDirection: "row", alignItems: "center", padding: 4, paddingLeft: 11, gap: 7 }}>
              <Image src={searchIcon} style={{ width: 19, height: 19, tintColor: props.theme.muted }} />
              <Input accessibilityLabel="搜索书库" placeholder="搜索书名、作者或正文" value={props.query}
                onChange={({ value }) => { props.setQuery(value); filterError.set(""); }} onSubmit={submit} returnKeyType="search"
                maxLength={4096} autoCapitalize="none" autoCorrect={false}
                style={{ flex: 1, minWidth: 0, minHeight: 48, fontSize: 15, color: props.theme.text,
                  placeholderColor: props.theme.muted, backgroundColor: props.theme.chrome }} />
              <Action label="搜索" minWidth={68} theme={props.theme} primary onPress={submit} disabled={props.state.searchLoading} />
            </View>
            <View style={{ borderTopWidth: 1, borderTopColor: props.theme.border, flexDirection: "row",
              alignItems: "center", justifyContent: "space-between", paddingHorizontal: 5 }}>
              <Button accessibilityLabel="筛选与排序" expanded={panel() === "filters"} onPress={openFilters}
                activeStyle={{ backgroundColor: props.theme.pressed }}
                style={{ flexDirection: "row", gap: 3, paddingHorizontal: 4, minHeight: 44, alignItems: "center" }}>
                <Image src={filterIcon} style={{ width: 16, height: 16, tintColor: props.theme.accent }} />
                <Text style={{ fontSize: 13, fontWeight: "600", color: props.theme.accent }}>
                  {"筛选与排序" + (count() ? " · " + count() : "")}
                </Text>
                <Text style={{ color: props.theme.accent, fontSize: 10 }}>{panel() === "filters" ? "▲" : "▼"}</Text>
              </Button>
              <SearchLink theme={props.theme} label="语法帮助" press={() => panel.set(panel() === "help" ? "" : "help")} />
              <SearchLink theme={props.theme} label="清空" press={reset} disabled={props.state.searchLoading} />
              <SearchLink theme={props.theme} label="网页发现 ↗" press={props.online} />
            </View>
            <If when={panel() === "filters"}>
              <If when={filterError() || optionsError() || loadingOptions()}>
                <View style={{ paddingHorizontal: 14, paddingBottom: 12, gap: 8 }}>
                  <TextNotice theme={props.theme} error={!!optionsError() || !!filterError()}>
                    {optionsError() || filterError() || "正在读取筛选条件…"}
                  </TextNotice>
                  <If when={optionsError() && !props.state.loginRequired}>
                    <Action label="重试" theme={props.theme} onPress={() => void loadOptions()} />
                  </If>
                </View>
              </If>
              <If when={options()}>
                <SearchFields theme={props.theme} options={options()!} filters={filters()} submit={submit}
                  change={(value) => { filters.set(value); filterError.set(""); }}
                  loading={!!props.state.searchLoading} settings={props.settings} />
              </If>
            </If>
            <If when={panel() === "help"}>
              <View style={{ paddingHorizontal: 14, paddingBottom: 14 }}>
                <TextNotice theme={props.theme}>{"苹果 香蕉　同时包含两个词\n苹果 OR 香蕉　包含任意一个词\n苹果 -香蕉　包含苹果，排除香蕉\n\"机器学习\"　按完整短语匹配\ntitle:三体　只搜索标题\ncomput*　匹配以 comput 开头的词"}</TextNotice>
              </View>
            </If>
          </View>
          <If when={props.state.searchLoading}>
            <TextNotice theme={props.theme}>正在搜索…</TextNotice>
          </If>
          <If when={props.state.searchError}>
            <TextNotice theme={props.theme} error={!props.state.loginRequired}>{props.state.searchError ?? ""}</TextNotice>
          </If>
          <If when={props.state.loginRequired}>
            <Action label="登录实例" theme={props.theme} onPress={props.signIn} primary />
          </If>
          <If when={props.state.searchPage && !props.state.searchLoading}>
            <View style={{ flexDirection: "row", alignItems: "center", gap: 10, paddingHorizontal: 3 }}>
              <Text accessibilityLiveRegion="polite" style={{ fontSize: 13, fontWeight: "700", color: props.theme.text }}>
                {(props.state.searchTotal ?? -1) < 0 ? "本页 " + items().length + " 条" : "共 " + props.state.searchTotal + " 条结果"}
              </Text>
              <Text style={{ flex: 1, fontSize: 12, color: props.theme.muted, numberOfLines: 1 }}>
                {props.state.searchParams?.query || "按筛选条件搜索"}
              </Text>
              <If when={!!items().length && !!props.state.searchPageSize && (props.state.searchNext || (props.state.searchPage ?? 1) > 1)}>
                <Text style={{ fontSize: 12, color: props.theme.muted }}>
                  {"第 " + number(0) + "–" + number(items().length - 1) + " 条"}
                </Text>
              </If>
            </View>
            <If when={!items().length}>
              <TextNotice theme={props.theme}>
                {(props.state.searchTotal ?? 0) > 0 ? "这一页没有更多结果，请返回前面的页码。" : "没有找到匹配的书目。试试更短的关键词，或放宽筛选条件。"}
              </TextNotice>
            </If>
          </If>
          <Each of={items()} key={(item) => item.key}>
            {(item, index) => (
              <SearchResult theme={props.theme} item={item()} number={number(index())} ink={props.state.ink}
                term={props.state.searchParams?.query ?? ""} busy={!!props.state.opening || !!props.state.searchLoading}
                open={() => props.open(item().document || item().preview)} />
            )}
          </Each>
        </View>
      </Scroll>
      <If when={props.state.searchNext || (props.state.searchPage ?? 1) > 1}>
        <SearchPager theme={props.theme} state={props.state} page={(page) => { toTop(); props.page(page); }} />
      </If>
    </View>
  );
}

function FileList(props: {
  theme: Theme; state: State; connect: () => void; signIn: () => void; visit: (path: string) => void;
  more: () => void; open: (path: string) => void;
}) {
  let scroll: ScrollRef | undefined;
  let lastPath = props.state.directoryPath ?? "";
  effect(() => {
    const nextPath = props.state.directoryPath ?? "";
    if (nextPath !== lastPath) {
      lastPath = nextPath;
      scroll?.scrollTo({ y: 0, animated: false });
    }
  });
  return (
    <Scroll ref={(node) => { scroll = node; }} style={{ flex: 1 }} contentStyle={{ alignItems: "center" }}
      keyboardShouldPersistTaps="handled" keyboardDismissMode="on-drag">
      <View style={{ ...pageColumn, gap: 12 }}>
        <Heading theme={props.theme}>文件</Heading>
        <If when={!props.state.address}>
          <TextNotice theme={props.theme}>连接实例后即可浏览文库文件。</TextNotice>
          <Action label="连接实例" theme={props.theme} primary onPress={props.connect} />
        </If>
        <If when={props.state.directoryLoading && !props.state.directoryItems?.length}>
          <TextNotice theme={props.theme}>正在加载目录…</TextNotice>
        </If>
        <If when={props.state.loginRequired}>
          <TextNotice theme={props.theme}>{props.state.directoryError || "登录实例后可浏览文库文件。"}</TextNotice>
          <Action label="登录实例" theme={props.theme} primary onPress={props.signIn} />
        </If>
        <If when={props.state.directoryTitle}>
          <Text style={{ fontSize: 17, fontWeight: "700", color: props.theme.text }}>{props.state.directoryTitle}</Text>
          <If when={(props.state.directoryCrumbs?.length ?? 0) > 1}>
            <Scroll horizontal style={{ flexGrow: 0 }} contentStyle={{ flexDirection: "row", alignItems: "center", gap: 4 }}>
              <Each of={props.state.directoryCrumbs ?? []} key={(crumb) => crumb.path || "root"}>
                {(crumb, idx) => (
                  <View style={{ flexDirection: "row", alignItems: "center", gap: 4 }}>
                    <If when={idx() > 0}>
                      <Text style={{ fontSize: 12, color: props.theme.muted }}>/</Text>
                    </If>
                    <Button accessibilityLabel={crumb().name}
                      activeStyle={{ backgroundColor: props.theme.pressed }}
                      onPress={() => props.visit(crumb().path)}
                      style={{ minHeight: 44, paddingHorizontal: 6, justifyContent: "center", borderRadius: 6 }}>
                      <Text style={{
                        fontSize: 13,
                        fontWeight: idx() === (props.state.directoryCrumbs?.length ?? 0) - 1 ? "700" : "500",
                        color: idx() === (props.state.directoryCrumbs?.length ?? 0) - 1 ? props.theme.text : props.theme.accent,
                      }}>{crumb().name}</Text>
                    </Button>
                  </View>
                )}
              </Each>
            </Scroll>
            <Action label="上一级" theme={props.theme}
              onPress={() => props.visit(props.state.directoryCrumbs?.at(-2)?.path ?? "")} />
          </If>
          <If when={!props.state.directoryItems?.length && !props.state.directoryLoading && !props.state.directoryMore}>
            <TextNotice theme={props.theme}>此目录没有可显示的项目。</TextNotice>
          </If>
          <Each of={props.state.directoryItems ?? []} key={(item) => item.path + "|" + item.name}>
            {(item) => (
              <Entry theme={props.theme} title={item().name} icon={item().kind === "directory" ? filesIcon : undefined}
                detail={item().unavailable || (item().kind === "directory" ? "文件夹" : item().supported ?
                  item().format.toUpperCase() : "此文件暂不支持阅读")}
                disabled={!!item().unavailable || !!props.state.opening || (item().kind === "file" && !item().supported)}
                onPress={() => item().kind === "directory" ? props.visit(item().path) : props.open(item().path)} />
            )}
          </Each>
          <If when={props.state.directoryMore && !props.state.directoryError}>
            <Action label={props.state.directoryLoading ? "正在加载…" : "加载更多文件"} theme={props.theme} onPress={props.more}
              disabled={props.state.directoryLoading} />
          </If>
        </If>
        <If when={props.state.directoryError && !props.state.loginRequired}>
          <TextNotice theme={props.theme} error>{props.state.directoryError!}</TextNotice>
          <Action label="刷新目录" theme={props.theme} onPress={() => props.visit(props.state.directoryPath ?? "")} />
          <If when={props.state.directoryPath && !props.state.directoryTitle}>
            <Action label="返回文库根目录" theme={props.theme} onPress={() => props.visit("")} />
          </If>
        </If>
      </View>
    </Scroll>
  );
}

function formatDate(timestamp: number) {
  const local = new Date(timestamp);
  const twoDigits = (number: number) => String(number).padStart(2, "0");
  return local.getFullYear() + "-" + twoDigits(local.getMonth() + 1) + "-" + twoDigits(local.getDate())
    + " " + twoDigits(local.getHours()) + ":" + twoDigits(local.getMinutes());
}

function BookRows(props: {
  theme: Theme; books: Book[]; open: (id: string) => void; manage: (id: string) => void;
}) {
  return (
    <Each of={props.books} key={(book) => book.id}>
      {(book) => (
        <View style={{
          flexDirection: "row", alignItems: "center", gap: 8, padding: 8, borderRadius: 12,
          borderWidth: 1, borderColor: props.theme.border, backgroundColor: props.theme.chrome,
        }}>
          <View style={{ flex: 1, minWidth: 0 }}>
            <Row theme={props.theme} title={book().name} roleLabel={"打开 " + book().name}
              detail={formatDate(book().opened) + " · " + book().reads + " 次"}
              onPress={() => props.open(book().id)} />
          </View>
          <Action label="管理" minWidth={62} theme={props.theme} onPress={() => props.manage(book().id)} />
        </View>
      )}
    </Each>
  );
}

function ShelfTilePreview(props: { theme: Theme; tile: ShelfPreview }) {
  return (
    <View style={{
      borderRadius: 4, borderWidth: 1, borderColor: props.theme.border,
      backgroundColor: props.tile.kind === "group" ? props.theme.selected : props.theme.chrome,
      padding: 4, justifyContent: "space-between", overflow: "hidden",
    }}>
      <Text style={{
        fontSize: 8, lineHeight: 10, fontWeight: props.tile.kind === "group" ? "700" : "500",
        color: props.theme.text, numberOfLines: 2,
      }}>
        {props.tile.kind === "group" ? "▸ " + props.tile.title : props.tile.title}
      </Text>
      <Text style={{ fontSize: 7, color: props.theme.muted, textAlign: "center", numberOfLines: 1 }}>
        {props.tile.kind === "group" ? "文件夹" : "-" + props.tile.format + "-"}
      </Text>
    </View>
  );
}

function localShelfEntry(entry: ShelfEntry) {
  return entry.kind === "group" || entry.downloaded;
}

function SelectionBadge(props: { theme: Theme; selected: boolean }) {
  return (
    <View style={{
      position: "absolute", right: 6, bottom: 6, width: 22, height: 22, borderRadius: 11,
      borderWidth: 1.5, borderColor: props.selected ? props.theme.accent : props.theme.border,
      backgroundColor: props.selected ? props.theme.accent : props.theme.chrome,
      alignItems: "center", justifyContent: "center",
    }}>
      <If when={props.selected}>
        <Text style={{ fontSize: 12, fontWeight: "700", color: props.theme.onAccent }}>✓</Text>
      </If>
    </View>
  );
}

function ShelfBookCard(props: {
  theme: Theme; ink: boolean; book: ShelfBookEntry; editMode: boolean; selected: boolean;
}) {
  const formatLabel = () => {
    if (props.book.format === "FOLDER") return "文件夹";
    const fmt = props.book.format.trim() || "DOC";
    return "-" + fmt + "-";
  };
  return (
    <View style={{
      width: "100%", aspectRatio: "3 / 4", borderRadius: 8, overflow: "hidden",
      borderWidth: 1, borderColor: props.selected ? props.theme.accent : props.theme.border,
      backgroundColor: props.theme.chrome, padding: 8, justifyContent: "space-between",
      boxShadow: props.ink ? undefined : [{ x: 0, y: 2, blur: 6, color: "#00000012" }],
    }}>
      <View style={{ gap: 5, minWidth: 0 }}>
        <View style={{ flexDirection: "row", alignItems: "center", justifyContent: "space-between", gap: 3 }}>
          <If when={props.book.pinned || props.book.progress >= 99.5} else={<View />}>
            <View style={{
              paddingHorizontal: 4, paddingVertical: 1.5, borderRadius: 4,
              backgroundColor: props.book.pinned ? props.theme.accent : props.theme.muted,
            }}>
              <Text style={{ fontSize: 8.5, fontWeight: "700", color: props.theme.onAccent }}>
                {props.book.pinned ? "置顶" : "读完"}
              </Text>
            </View>
          </If>
          <View style={{
            paddingHorizontal: 4, paddingVertical: 1.5, borderRadius: 4,
            backgroundColor: props.book.downloaded ? props.theme.accent : props.theme.panel,
            borderWidth: 1, borderColor: props.book.downloaded ? props.theme.accent : props.theme.border,
          }}>
            <Text style={{ fontSize: 9.5, fontWeight: "600", color: props.book.downloaded ? props.theme.onAccent : props.theme.muted }}>
              {props.book.downloaded ? "已下载" : "在线"}
            </Text>
          </View>
        </View>
        <If when={props.book.bookCount > 1} else={
          <Text style={{ fontSize: 11, lineHeight: 15, color: props.theme.muted, numberOfLines: 2 }}>
            {props.book.folderName || "单本原件"}
          </Text>
        }>
          <Text style={{ fontSize: 12.5, lineHeight: 16.5, fontWeight: "700", color: props.theme.text, numberOfLines: 2 }}>
            {props.book.folderName}
          </Text>
          <Text style={{ fontSize: 10.5, lineHeight: 14, color: props.theme.muted, numberOfLines: 2 }}>
            {props.book.lastFileName}
          </Text>
        </If>
      </View>
      <Text style={{ fontSize: 10, color: props.theme.muted, textAlign: "center", numberOfLines: 1 }}>
        {formatLabel()}
      </Text>
      <If when={props.editMode}>
        <SelectionBadge theme={props.theme} selected={props.selected} />
      </If>
    </View>
  );
}

function ShelfGroupCard(props: {
  theme: Theme; group: ShelfGroupEntry; editMode: boolean; selected: boolean;
}) {
  return (
    <View style={{
      width: "100%", aspectRatio: "3 / 4", borderRadius: 8, overflow: "hidden",
      borderWidth: 1, borderColor: props.selected ? props.theme.accent : props.theme.border,
      backgroundColor: props.theme.panel, padding: 5,
    }}>
      <If when={props.group.previews.length > 0} else={
        <View style={{ flex: 1, alignItems: "center", justifyContent: "center" }}>
          <Text style={{ fontSize: 11, color: props.theme.muted }}>空文件夹</Text>
        </View>
      }>
        <View style={{ display: "grid", gridTemplateColumns: "repeat(2, 1fr)", gap: 4, flex: 1 }}>
          <Each of={props.group.previews} key={(p, i) => i + ":" + p.title}>
            {(tile) => <ShelfTilePreview theme={props.theme} tile={tile()} />}
          </Each>
        </View>
      </If>
      <If when={props.group.pinned}>
        <View style={{
          position: "absolute", left: 6, top: 6, paddingHorizontal: 5, paddingVertical: 1.5,
          borderRadius: 4, backgroundColor: props.theme.accent,
        }}>
          <Text style={{ fontSize: 8.5, fontWeight: "700", color: props.theme.onAccent }}>置顶</Text>
        </View>
      </If>
      <If when={props.editMode}>
        <SelectionBadge theme={props.theme} selected={props.selected} />
      </If>
    </View>
  );
}

function Bookshelf(props: {
  theme: Theme;
  ink: boolean;
  state: State;
  editMode: boolean;
  selectedGroups: string[];
  selectedItems: string[];
  onToggleEdit: () => void;
  onSelectAll: () => void;
  onToggleSelect: (entry: ShelfEntry) => void;
  onOpenGroup: (id: string) => void;
  onCreateGroup: () => void;
  onSort: () => void;
  onGroupMenu: () => void;
  onItemMenu: (entry: ShelfEntry) => void;
  onOpenBook: (id: string) => void;
  onRetry: () => void;
  signIn: () => void;
  onAnalysis: () => void;
  onDiscover: () => void;
}) {
  const allEntries = () => props.state.shelfEntries ?? [];
  const entries = () => props.editMode ? allEntries().filter(localShelfEntry) : allEntries();
  const canEdit = () => allEntries().some(localShelfEntry);
  const inSubgroup = () => !!(props.state.shelfGroupId ?? "");
  const totalSelected = () => props.selectedGroups.length + props.selectedItems.length;
  const allSelected = () => entries().length > 0 && totalSelected() === entries().length;
  const isSelected = (entry: ShelfEntry) => entry.kind === "group"
    ? props.selectedGroups.includes(entry.id)
    : props.selectedItems.includes(entry.key);
  const coverSubtitle = (entry: ShelfBookEntry) => {
    if (!entry.downloaded) return entry.format === "FOLDER" ? "点开选书" : "点击下载";
    if (entry.progress >= 0) {
      const pct = "已读" + entry.progress.toFixed(1) + "%";
      return entry.bookCount > 1 ? pct + " · " + entry.bookCount + "本" : pct;
    }
    return entry.bookCount > 1 ? "共" + entry.bookCount + "本" : entry.opened > 0 ? "继续阅读" : "未读";
  };

  return (
    <Scroll style={{ flex: 1 }} contentStyle={{ alignItems: "center" }}
      keyboardShouldPersistTaps="handled" keyboardDismissMode="on-drag">
      <View style={{ width: "100%", maxWidth: 680, paddingHorizontal: 16, paddingTop: 18, paddingBottom: 24, gap: 14 }}>
        <If when={!props.editMode} else={
          <View style={{ flexDirection: "row", alignItems: "center", justifyContent: "space-between", minHeight: 44 }}>
            <Button accessibilityLabel={allSelected() ? "取消全选" : "全选"} onPress={props.onSelectAll}
              activeStyle={{ backgroundColor: props.theme.pressed }}
              style={{ minHeight: 44, paddingHorizontal: 10, justifyContent: "center", borderRadius: 8 }}>
              <Text style={{ fontSize: 15, color: props.theme.accent, fontWeight: "600" }}>
                {allSelected() ? "取消全选" : "全选"}
              </Text>
            </Button>
            <Text style={{ fontSize: 17, fontWeight: "700", color: props.theme.text }}>
              {totalSelected() > 0 ? "已选 " + totalSelected() + " 项" : "编辑本机书架"}
            </Text>
            <Button accessibilityLabel="完成" onPress={props.onToggleEdit}
              activeStyle={{ backgroundColor: props.theme.pressed }}
              style={{ minHeight: 44, paddingHorizontal: 10, justifyContent: "center", borderRadius: 8 }}>
              <Text style={{ fontSize: 15, color: props.theme.accent, fontWeight: "700" }}>完成</Text>
            </Button>
          </View>
        }>
          <View style={{ gap: 8 }}>
            <View style={{ flexDirection: "row", alignItems: "center", justifyContent: "space-between", gap: 8 }}>
              <View style={{ flexDirection: "row", alignItems: "center", gap: 8, flex: 1, minWidth: 0 }}>
                <If when={inSubgroup()}>
                  <Button accessibilityLabel="返回上一级" onPress={() => {
                    const crumbs = props.state.shelfCrumbs ?? [];
                    const parent = crumbs.length >= 2 ? crumbs[crumbs.length - 2].id : "";
                    props.onOpenGroup(parent);
                  }} activeStyle={{ backgroundColor: props.theme.pressed }}
                    style={{
                      minWidth: 44, minHeight: 44, borderRadius: 22, alignItems: "center", justifyContent: "center",
                      backgroundColor: props.theme.chrome, borderWidth: 1, borderColor: props.theme.border,
                    }}>
                    <Text style={{ fontSize: 20, fontWeight: "700", color: props.theme.text }}>‹</Text>
                  </Button>
                </If>
                <Text role="header" style={{ fontSize: 26, fontWeight: "700", color: props.theme.text, numberOfLines: 1, flexShrink: 1 }}>
                  {inSubgroup() ? (props.state.shelfGroupName || "文件夹") : "书架"}
                </Text>
              </View>
              <View style={{ flexDirection: "row", alignItems: "center", gap: 6 }}>
                <Button accessibilityLabel={inSubgroup() ? "新建子分组" : "新建分组"} onPress={props.onCreateGroup}
                  activeStyle={{ backgroundColor: props.theme.pressed }}
                  style={{
                    minHeight: 44, paddingHorizontal: 12, justifyContent: "center", borderRadius: 22,
                    borderWidth: 1, borderColor: props.theme.border, backgroundColor: props.theme.chrome,
                  }}>
                  <Text style={{ fontSize: 13, fontWeight: "600", color: props.theme.text }}>
                    {inSubgroup() ? "+ 子分组" : "+ 分组"}
                  </Text>
                </Button>
                <If when={inSubgroup()}>
                  <Button accessibilityLabel="文件夹操作" onPress={props.onGroupMenu}
                    activeStyle={{ backgroundColor: props.theme.pressed }}
                    style={{
                      minHeight: 44, paddingHorizontal: 12, justifyContent: "center", borderRadius: 22,
                      borderWidth: 1, borderColor: props.theme.border, backgroundColor: props.theme.chrome,
                    }}>
                    <Text style={{ fontSize: 13, fontWeight: "600", color: props.theme.text }}>管理</Text>
                  </Button>
                </If>
              </View>
            </View>

            <If when={inSubgroup() && (props.state.shelfCrumbs?.length ?? 0) > 1}>
              <Scroll horizontal style={{ flexGrow: 0 }} contentStyle={{ flexDirection: "row", alignItems: "center", gap: 4 }}>
                <Each of={props.state.shelfCrumbs ?? []} key={(c) => c.id || "root"}>
                  {(crumb, idx) => (
                    <View style={{ flexDirection: "row", alignItems: "center", gap: 4 }}>
                      <If when={idx() > 0}>
                        <Text style={{ fontSize: 12, color: props.theme.muted }}>/</Text>
                      </If>
                      <Button accessibilityLabel={crumb().name} onPress={() => props.onOpenGroup(crumb().id)}
                        activeStyle={{ backgroundColor: props.theme.pressed }}
                        style={{ minHeight: 44, paddingHorizontal: 6, justifyContent: "center", borderRadius: 6 }}>
                        <Text style={{
                          fontSize: 13,
                          fontWeight: crumb().id === (props.state.shelfGroupId ?? "") ? "700" : "500",
                          color: crumb().id === (props.state.shelfGroupId ?? "") ? props.theme.text : props.theme.accent,
                        }}>{crumb().name}</Text>
                      </Button>
                    </View>
                  )}
                </Each>
              </Scroll>
            </If>

            <View style={{ flexDirection: "row", alignItems: "center", justifyContent: "space-between", gap: 8 }}>
              <Button accessibilityLabel="查看阅读统计" onPress={props.onAnalysis}
                activeStyle={{ backgroundColor: props.theme.pressed }}
                style={{
                  minHeight: 44, paddingHorizontal: 12, justifyContent: "center", borderRadius: 22,
                  backgroundColor: props.theme.panel, borderWidth: 1, borderColor: props.theme.border,
                }}>
                <Text style={{ fontSize: 12, color: props.theme.muted }}>
                  {"累计打开 " + (props.state.readingTotal ?? 0) + " 次 · 共 " + (props.state.shelfTotalBooks ?? 0) + " 项 ▸"}
                </Text>
              </Button>
              <View style={{ flexDirection: "row", alignItems: "center", gap: 6 }}>
                <Button accessibilityLabel="排序" onPress={props.onSort}
                  activeStyle={{ backgroundColor: props.theme.pressed }}
                  style={{ minHeight: 44, paddingHorizontal: 8, justifyContent: "center", borderRadius: 8 }}>
                  <Text style={{ fontSize: 13.5, color: props.theme.text }}>
                    {props.state.shelfSort === "name" ? "名称 ▾" : "排序 ▾"}
                  </Text>
                </Button>
                <View style={{ width: 1, height: 14, backgroundColor: props.theme.border }} />
                <Button accessibilityLabel="编辑书架" onPress={props.onToggleEdit}
                  disabled={!canEdit()} activeStyle={{ backgroundColor: props.theme.pressed }}
                  style={{ minHeight: 44, paddingHorizontal: 8, justifyContent: "center", borderRadius: 8 }}>
                  <Text style={{
                    fontSize: 13.5, fontWeight: "600",
                    color: canEdit() ? props.theme.text : props.theme.disabled,
                  }}>编辑</Text>
                </Button>
              </View>
            </View>
          </View>
        </If>

        <If when={props.state.shelfError}>
          <TextNotice theme={props.theme} error>无法读取下载书目。</TextNotice>
        </If>
        <If when={!inSubgroup() && !props.editMode && !!props.state.shelfNotice}>
          <TextNotice theme={props.theme}>{props.state.shelfNotice!}</TextNotice>
          <If when={props.state.loginRequired} else={
            <Action label="重试" theme={props.theme} onPress={props.onRetry} />
          }>
            <Action label="登录实例" theme={props.theme} primary onPress={props.signIn} />
          </If>
        </If>
        <If when={entries().length > 0 || !props.state.shelfError}>
          <If when={entries().length === 0 && props.state.shelfLoading}>
            <TextNotice theme={props.theme}>正在加载账号收藏…</TextNotice>
          </If>
          <If when={entries().length === 0 && !props.state.shelfLoading}>
            <View style={{
              alignItems: "center", padding: 24, paddingVertical: 34, gap: 14, borderRadius: 12,
              borderWidth: 1, borderColor: props.theme.border, backgroundColor: props.theme.panel,
            }}>
              <Image src={inSubgroup() ? filesIcon : shelfIcon} style={{ width: 32, height: 32, tintColor: props.theme.accent }} />
              <Text style={{ fontSize: 18, fontWeight: "700", color: props.theme.text }}>
                {inSubgroup() ? "此文件夹还是空的" : "书架还是空的"}
              </Text>
              <Text style={{ fontSize: 14, color: props.theme.muted, textAlign: "center" }}>
                {inSubgroup()
                  ? "长按任意书目或使用书架「编辑 → 移动至」把书籍放入此文件夹，也可在此新建子分组。"
                  : "这里会显示本机下载和账号收藏。点开在线书目即可下载阅读。"}
              </Text>
              <If when={!inSubgroup()} else={
                <Action label="在此新建子分组" theme={props.theme} onPress={props.onCreateGroup} />
              }>
                <Action label="前往发现" theme={props.theme} onPress={props.onDiscover} />
              </If>
            </View>
          </If>

          <If when={entries().length > 0}>
            <View style={{ display: "grid", gridTemplateColumns: "repeat(3, 1fr)", columnGap: 14, rowGap: 18 }}>
              <Each of={entries()} key={(e) => e.kind === "group" ? "g:" + e.id : "b:" + e.key}>
                {(entry) => {
                  const selected = () => isSelected(entry());
                  const group = () => {
                    const current = entry();
                    return current.kind === "group" ? current : undefined;
                  };
                  const book = () => {
                    const current = entry();
                    return current.kind === "book" ? current : undefined;
                  };
                  const busy = () => !!props.state.opening && entry().kind === "book";
                  return (
                    <View role="button" accessible
                      accessibilityState={props.editMode ? { selected: selected() } : undefined}
                      accessibilityLabel={(() => {
                        const g = group();
                        if (g) return g.name;
                        const b = book()!;
                        return b.title + (b.downloaded ? "，已下载" : "，在线");
                      })()}
                      onPress={() => {
                        const current = entry();
                        if (props.editMode) {
                          props.onToggleSelect(current);
                          return;
                        }
                        if (current.kind === "group") {
                          props.onOpenGroup(current.id);
                        } else if (!props.state.opening) {
                          props.onOpenBook(current.openBookId);
                        }
                      }}
                      onLongPress={() => {
                        const current = entry();
                        if (!props.editMode && !props.state.opening && localShelfEntry(current)) {
                          props.onItemMenu(current);
                        }
                      }}
                      activeStyle={{ opacity: 0.82 }}
                      style={{ gap: 7, opacity: busy() ? 0.65 : 1 }}
                    >
                      <If when={group()}>
                        {(g) => (
                          <ShelfGroupCard theme={props.theme} group={g()} editMode={props.editMode} selected={selected()} />
                        )}
                      </If>
                      <If when={book()}>
                        {(b) => (
                          <ShelfBookCard theme={props.theme} ink={props.ink} book={b()} editMode={props.editMode} selected={selected()} />
                        )}
                      </If>
                      <View style={{ gap: 2, paddingHorizontal: 1 }}>
                        <Text style={{ fontSize: 13.5, lineHeight: 17.5, fontWeight: "600", color: props.theme.text, numberOfLines: 2 }}>
                          {(() => {
                            const g = group();
                            return g ? g.name : book()!.title;
                          })()}
                        </Text>
                        <Text style={{ fontSize: 11.5, color: props.theme.muted, numberOfLines: 1 }}>
                          {(() => {
                            const g = group();
                            if (g) {
                              return g.subgroupCount > 0
                                ? g.subgroupCount + "个分组 · 共" + g.itemCount + "本"
                                : "共" + g.itemCount + "本";
                            }
                            return coverSubtitle(book()!);
                          })()}
                        </Text>
                      </View>
                    </View>
                  );
                }}
              </Each>
            </View>
          </If>
        </If>
      </View>
    </Scroll>
  );
}

function searchDescription(params: SearchRequest) {
  const sort = searchSorts.find((item) => item.value === params.sort)?.title;
  return [
    params.dir, params.after && params.after + " 起", params.before && params.before + " 前",
    sort ? sort + (params.ascending === "1" ? "升序" : "降序") : params.ascending === "1" && "升序",
    params.stem === "1" ? "开启词干" : params.stem === "0" && "关闭词干",
    params.collapsedups === "1" ? "合并重复" : params.collapsedups === "0" && "不合并重复",
  ].filter(Boolean).join(" · ");
}

function SearchHistory(props: {
  theme: Theme; state: State; signIn: () => void; replay: (params: SearchRequest) => void;
}) {
  const records = signal<PastSearch[]>([]);
  const cursor = signal("");
  const enabled = signal(true);
  const loading = signal(false);
  const error = signal("");
  const load = async () => {
    if (loading()) return;
    loading.set(true);
    error.set("");
    try {
      const page = await host.call<SearchHistoryPage>("novels.searchHistory", cursor());
      records.set([...records(), ...page.items]);
      cursor.set(page.cursor);
      enabled.set(page.enabled);
    } catch (cause) {
      error.set(cause instanceof Error ? cause.message : "无法读取搜索历史。");
    } finally {
      loading.set(false);
    }
  };
  load();
  return (
    <View style={{ gap: 10 }}>
      <If when={!enabled()}>
        <TextNotice theme={props.theme}>账号已暂停记录新搜索。</TextNotice>
      </If>
      <If when={!loading() && !error() && !records().length}>
        <TextNotice theme={props.theme}>当前账号还没有搜索记录。</TextNotice>
      </If>
      <If when={records().length > 0 && !props.state.loginRequired}>
        <TextNotice theme={props.theme}>当前账号的搜索记录，点按可重新搜索。</TextNotice>
        <Each of={records()} key={(item) => item.id}>
          {(item) => (
            <Entry theme={props.theme}
              title={item().params.query || searchDescription(item().params) || "按筛选条件搜索"}
              detail={[item().params.query && searchDescription(item().params),
                formatDate(item().time) + " · " + item().total + " 条结果"].filter(Boolean).join("\n")}
              disabled={props.state.searchLoading} onPress={() => props.replay(item().params)} />
          )}
        </Each>
      </If>
      <If when={loading()}>
        <TextNotice theme={props.theme}>正在加载搜索历史…</TextNotice>
      </If>
      <If when={error()}>
        <TextNotice theme={props.theme} error={!props.state.loginRequired}>{error()}</TextNotice>
        <If when={props.state.loginRequired} else={<Action theme={props.theme} label="重试" onPress={load} />}>
          <Action theme={props.theme} primary label="登录实例" onPress={props.signIn} />
        </If>
      </If>
      <If when={!!cursor() && !loading() && !error()}>
        <Action theme={props.theme} label="加载更早的搜索" onPress={load} />
      </If>
    </View>
  );
}

function HistoryPage(props: {
  theme: Theme; state: State; navigate: (page: Tab | MorePage) => void;
  web: (target: string) => void; replay: (params: SearchRequest) => void;
  open: (id: string) => void; manage: (id: string) => void;
}) {
  const searching = () => props.state.screen === "search_history";
  const sections = [
    { screen: "history", label: "阅读历史" }, { screen: "search_history", label: "搜索历史" },
  ] as const;
  const books = () => props.state.history ?? [];
  return (
    <Page>
      <View style={{ flexDirection: "row", alignItems: "center", justifyContent: "space-between", minHeight: 44 }}>
        <Heading theme={props.theme}>历史</Heading>
        <If when={searching() && !!props.state.address}>
          <SearchLink theme={props.theme} label="网页管理" press={() => props.web("searchHistory")} />
        </If>
      </View>
      <View style={{
        flexDirection: "row", backgroundColor: props.theme.panel, padding: 3, borderRadius: 11,
        borderWidth: 1, borderColor: props.theme.border,
      }}>
        {sections.map((section) => (
          <Button accessibilityLabel={section.label} selected={props.state.screen === section.screen}
            selectedStyle={{ backgroundColor: props.theme.accent }}
            onPress={() => { if (props.state.screen !== section.screen) props.navigate(section.screen); }}
            style={{ flex: 1, minHeight: 44, borderRadius: 8, alignItems: "center", justifyContent: "center" }}>
            <Text style={{ fontSize: 15, fontWeight: "600",
              color: props.state.screen === section.screen ? props.theme.onAccent : props.theme.muted }}>{section.label}</Text>
          </Button>
        ))}
      </View>
      <If when={searching()}>
        <If when={props.state.address} else={
          <View style={{ gap: 10 }}>
            <TextNotice theme={props.theme}>连接实例后即可查看账号搜索历史。</TextNotice>
            <Action theme={props.theme} primary label="连接实例" onPress={() => props.navigate("settings")} />
          </View>
        }>
          <SearchHistory theme={props.theme} state={props.state} signIn={() => props.web("signIn")} replay={props.replay} />
        </If>
      </If>
      <If when={!searching() && props.state.shelfError}>
        <TextNotice theme={props.theme} error>无法读取下载书目。</TextNotice>
      </If>
      <If when={!searching() && !props.state.shelfError}>
        <If when={books().length === 0} else={<TextNotice theme={props.theme}>此设备的阅读记录</TextNotice>}>
          <View style={{
            alignItems: "center", padding: 24, paddingVertical: 30, gap: 14, borderRadius: 12,
            borderWidth: 1, borderColor: props.theme.border, backgroundColor: props.theme.panel,
          }}>
            <Image src={historyIcon} style={{ width: 32, height: 32, tintColor: props.theme.accent }} />
            <Text style={{ fontSize: 18, fontWeight: "700", color: props.theme.text }}>还没有阅读记录</Text>
            <Text style={{ fontSize: 14, color: props.theme.muted, textAlign: "center" }}>
              打开小说后，阅读记录会显示在这里。
            </Text>
            <Action label="前往发现" theme={props.theme} onPress={() => props.navigate("discover")} />
          </View>
        </If>
        <BookRows theme={props.theme} books={books()} open={props.open} manage={props.manage} />
      </If>
    </Page>
  );
}

function AppUpdate(props: { theme: Theme; state: State; checkUpdates: () => void }) {
  return (
    <View style={{ flexDirection: "row", alignItems: "center", gap: 12, marginTop: 8 }}>
      <View style={{ flex: 1, gap: 4 }}>
        <Text style={{ fontSize: 15, fontWeight: "600", color: props.theme.text }}>Novels.db {props.state.appVersion}</Text>
        <TextNotice theme={props.theme}>{props.state.updateNotice || "通过 GitHub 检查更新"}</TextNotice>
      </View>
      <Action label={props.state.checkingUpdates ? "正在检查…" : "检查更新"} theme={props.theme}
        onPress={props.checkUpdates} disabled={props.state.checkingUpdates} />
    </View>
  );
}

function More(props: { theme: Theme; state: State; checkUpdates: () => void; words: () => void; navigate: (page: MorePage) => void;
                       online: () => void; account: () => void }) {
  return (
    <Page>
      <Heading theme={props.theme}>更多</Heading>
      <Entry theme={props.theme} icon={filesIcon} title="文件" detail="按目录浏览文库" onPress={() => props.navigate("files")} />
      <Entry theme={props.theme} icon={historyIcon} title="历史" detail="本机阅读和账号搜索记录" onPress={() => props.navigate("history")} />
      <Entry theme={props.theme} icon={searchIcon} title="词库" onPress={props.words} />
      <Entry theme={props.theme} icon={analysisIcon} title="阅读分析" detail="阅读时长、次数和书架统计" onPress={() => props.navigate("analysis")} />
      <Entry theme={props.theme} icon={filterIcon} title="设置" onPress={() => props.navigate("settings")} />
      <Entry theme={props.theme} icon={onlineIcon} title="在线功能" detail="账号书架、历史、分享和在线阅读" onPress={props.online} />
      <Entry theme={props.theme} icon={accountIcon} title="实例账号" onPress={props.account} />
      <AppUpdate theme={props.theme} state={props.state} checkUpdates={props.checkUpdates} />
    </Page>
  );
}

function readingDuration(seconds: number) {
  const minutes = Math.floor(seconds / 60);
  if (minutes >= 60) return Math.floor(minutes / 60) + " 小时 " + minutes % 60 + " 分";
  return (minutes ? minutes + " 分 " : "") + seconds % 60 + " 秒";
}

function Analysis(props: { theme: Theme; state: State }) {
  const downloads = () => props.state.downloadTotal ?? 0;
  const opened = () => props.state.openedDownloads ?? 0;
  const shelfCount = () => props.state.shelfError ? "—" : props.state.shelfLoading
    ? "统计中…" : (props.state.shelfTotalBooks ?? 0) + " 本";
  return (
    <Page>
      <Heading theme={props.theme}>阅读分析</Heading>
      <View style={{
        padding: 18, gap: 17, borderWidth: 1, borderRadius: 14,
        borderColor: props.theme.border, backgroundColor: props.theme.chrome,
      }}>
        <View style={{ flexDirection: "row", alignItems: "center", gap: 8 }}>
          <View style={{ flex: 1, gap: 6 }}>
            <Text style={{ fontSize: 15, color: props.theme.muted }}>累计阅读时长</Text>
            <Text style={{ fontSize: 29, fontWeight: "700", color: props.theme.accent }}>
              {readingDuration(props.state.readingSeconds ?? 0)}
            </Text>
          </View>
          <Image src={hills} style={{ width: 65, height: 52, tintColor: props.theme.accent }} />
        </View>
        <View style={{ height: 1, backgroundColor: props.theme.border }} />
        <View style={{ flexDirection: "row", gap: 17 }}>
          <View style={{ flex: 1, gap: 6 }}>
            <Text style={{ fontSize: 14, color: props.theme.muted }}>阅读次数</Text>
            <Text style={{ fontSize: 22, fontWeight: "700", color: props.theme.text }}>
              {(props.state.readingTotal ?? 0) + " 次"}
            </Text>
          </View>
          <View style={{ width: 1, backgroundColor: props.theme.border }} />
          <View style={{ flex: 1, gap: 6 }}>
            <Text style={{ fontSize: 14, color: props.theme.muted }}>书架本数</Text>
            <Text style={{ fontSize: 22, fontWeight: "700", color: props.theme.text }}>{shelfCount()}</Text>
          </View>
        </View>
      </View>
      <If when={!props.state.shelfError} else={<TextNotice theme={props.theme} error>无法读取本机书架。</TextNotice>}>
        <View style={{
          padding: 17, gap: 12, borderWidth: 1, borderRadius: 14,
          borderColor: props.theme.border, backgroundColor: props.theme.chrome,
        }}>
          <View style={{ flexDirection: "row", justifyContent: "space-between", alignItems: "center" }}>
            <Text style={{ fontSize: 16, fontWeight: "600", color: props.theme.text }}>本机下载</Text>
            <Text style={{ fontSize: 17, fontWeight: "700", color: props.theme.text }}>{downloads() + " 本"}</Text>
          </View>
          <If when={downloads() > 0}>
            <View style={{ flexDirection: "row", height: 9, borderRadius: 5, backgroundColor: props.theme.selected }}>
              <View style={{ flex: opened(), borderRadius: 5, backgroundColor: props.theme.accent }} />
              <View style={{ flex: downloads() - opened() }} />
            </View>
            <View style={{ flexDirection: "row", justifyContent: "space-between" }}>
              <Text style={{ fontSize: 14, color: props.theme.accent }}>{"已打开 " + opened() + " 本"}</Text>
              <Text style={{ fontSize: 14, color: props.theme.muted }}>{"未打开 " + (downloads() - opened()) + " 本"}</Text>
            </View>
          </If>
        </View>
        <If when={!props.state.shelfLoading}>
          <TextNotice theme={props.theme}>{props.state.localShelfOnly
            ? "未连接账号书架，书架本数仅统计本机下载。"
            : "下载与账号收藏已去重" + (props.state.shelfFolders
              ? "，另有 " + props.state.shelfFolders + " 个收藏文件夹。" : "。")}</TextNotice>
        </If>
      </If>
      <TextNotice theme={props.theme}>本机每次成功打开书籍计 1 次。仅在应用内前台阅读时计时。</TextNotice>
    </Page>
  );
}

function PreferenceToggle(props: { label: string; checked: boolean; toggle: () => void; theme: Theme }) {
  return (
    <View role="checkbox" accessibilityLabel={props.label}
      accessibilityState={{ checked: props.checked }} onPress={props.toggle}
      activeStyle={{ backgroundColor: props.theme.pressed }}
      style={{
        flexDirection: "row", alignItems: "center", gap: 12, padding: 12,
        minHeight: 48, borderRadius: 8, borderWidth: 1, borderColor: props.theme.border,
        backgroundColor: props.theme.chrome,
      }}>
      <View style={{
        width: 22, height: 22, borderWidth: 1, borderRadius: 4,
        borderColor: props.theme.accent, backgroundColor: props.checked ? props.theme.accent : props.theme.chrome,
        alignItems: "center", justifyContent: "center",
      }}>
        <If when={props.checked}>
          <Text style={{ color: props.theme.onAccent, fontSize: 14 }}>✓</Text>
        </If>
      </View>
      <Text style={{ color: props.theme.text, fontSize: 15, flex: 1 }}>{props.label}</Text>
    </View>
  );
}

function Settings(props: {
  theme: Theme;
  state: State;
  cancel: () => void;
  home: () => void;
  checkUpdates: () => void;
}) {
  const address = signal(props.state.address);
  const enabled = signal(props.state.ink);
  const volume = signal(props.state.volumePageKeys);
  const error = signal("");
  const saving = signal(false);
  const save = async () => {
    if (saving()) return;
    Keyboard.dismiss();
    saving.set(true);
    try {
      await host.call("novels.saveSettings", { address: address(), ink: enabled(), volumePageKeys: volume() });
    } catch (cause) {
      error.set(cause instanceof Error ? cause.message : "无法保存设置。");
    } finally {
      saving.set(false);
    }
  };

  return (
    <Page>
      <Heading theme={props.theme}>设置</Heading>
      <Text style={{ marginTop: 4, fontSize: 15, fontWeight: "600", color: props.theme.text }}>实例地址</Text>
      <Input accessibilityLabel="实例地址" accessibilityState={{ invalid: !!error() }}
        value={address()} onChange={({ value }) => { address.set(value); error.set(""); }} onSubmit={save}
        keyboardType="url" autoCapitalize="none" autoCorrect={false} returnKeyType="done"
        placeholder="https://example.org/library/"
        style={{
          minHeight: 48, paddingHorizontal: 12, paddingVertical: 10, borderRadius: 8, borderWidth: 1,
          borderColor: error() ? props.theme.error : props.theme.border, fontSize: 15,
          color: props.theme.text, placeholderColor: props.theme.muted, backgroundColor: props.theme.chrome,
        }}
      />
      <If when={error()}>
        <TextNotice theme={props.theme} error>{error()}</TextNotice>
      </If>
      <TextNotice theme={props.theme}>局域网 HTTP 不加密，请仅在可信网络使用。</TextNotice>
      <PreferenceToggle theme={props.theme} label="墨水屏模式 · 高对比灰阶"
        checked={enabled()} toggle={() => enabled.set(!enabled())} />
      <PreferenceToggle theme={props.theme} label="阅读时用音量键翻页"
        checked={volume()} toggle={() => volume.set(!volume())} />
      <View style={{ flexDirection: "row", gap: 8 }}>
        <Action label="取消" theme={props.theme} onPress={props.cancel} fill />
        <Action label="保存" theme={props.theme} onPress={save} primary fill disabled={saving()} />
      </View>
      <If when={props.state.address}>
        <Action label="返回实例首页" theme={props.theme} onPress={props.home} />
      </If>
      <AppUpdate theme={props.theme} state={props.state} checkUpdates={props.checkUpdates} />
    </Page>
  );
}

function App() {
  const state = signal(host.params as unknown as State);
  host.on<State>("novels.state", state.set);
  const query = signal(state().searchParams?.query ?? "");
  const todayFilter = signal<TodayFilter>(todayFilters[0]);
  const commandError = signal("");
  let address = state().address;
  let lastSearchParamsKey = JSON.stringify(state().searchParams ?? {});
  effect(() => {
    const s = state();
    const nextParamsKey = JSON.stringify(s.searchParams ?? {});
    if (s.address !== address) {
      address = s.address;
      lastSearchParamsKey = nextParamsKey;
      query.set(s.searchParams?.query ?? "");
      todayFilter.set(todayFilters[0]);
    } else if (nextParamsKey !== lastSearchParamsKey) {
      lastSearchParamsKey = nextParamsKey;
      query.set(s.searchParams?.query ?? "");
    }
  });
  const editMode = signal(false);
  const selectedGroups = signal<string[]>([]);
  const selectedItems = signal<string[]>([]);
  let lastShelfGroupId = state().shelfGroupId ?? "";
  let lastScreen = state().screen;
  effect(() => {
    const s = state();
    const groupId = s.shelfGroupId ?? "";
    if (s.screen !== lastScreen) commandError.set("");
    if (s.screen !== "shelf") {
      if (lastScreen === "shelf") {
        editMode.set(false);
        selectedGroups.set([]);
        selectedItems.set([]);
      }
      lastScreen = s.screen;
      lastShelfGroupId = groupId;
      return;
    }
    if (groupId !== lastShelfGroupId || s.screen !== lastScreen) {
      lastShelfGroupId = groupId;
      lastScreen = s.screen;
      editMode.set(false);
      selectedGroups.set([]);
      selectedItems.set([]);
      return;
    }
    const live = (s.shelfEntries ?? []).filter(localShelfEntry);
    if (!live.length) {
      if (editMode()) editMode.set(false);
      if (selectedGroups().length) selectedGroups.set([]);
      if (selectedItems().length) selectedItems.set([]);
      return;
    }
    const liveGroups = new Set(live.filter((e): e is ShelfGroupEntry => e.kind === "group").map((e) => e.id));
    const liveItems = new Set(live.filter((e): e is ShelfBookEntry => e.kind === "book").map((e) => e.key));
    const nextGroups = selectedGroups().filter((id) => liveGroups.has(id));
    const nextItems = selectedItems().filter((key) => liveItems.has(key));
    if (nextGroups.length !== selectedGroups().length) selectedGroups.set(nextGroups);
    if (nextItems.length !== selectedItems().length) selectedItems.set(nextItems);
  });
  async function call(name: string, data?: unknown, options?: { timeout?: number }) {
    commandError.set("");
    try {
      return await host.call(name, data, options);
    } catch (cause) {
      commandError.set(cause instanceof Error ? cause.message : "操作失败，请重试。");
      return undefined;
    }
  }
  const navigate = (page: Tab | MorePage | "cancelSettings") => call("novels.navigate", page);
  const web = (destination: string) => call("novels.web", destination);
  const theme = () => state().ink ? ink : color;
  const isText = () => state().screen === "text";
  const isWeb = () => state().screen === "web";
  const isDiscover = () => state().screen === "discover";
  const isToday = () => state().screen === "today";
  const isReading = () => isText() || (isWeb() && state().readingOnline);
  const open = (id: string) => call("novels.openBook", id);
  const manage = (id: string) => call("novels.manageBook", id);
  const toggleSelectEntry = (entry: ShelfEntry) => {
    if (entry.kind === "group") {
      const cur = selectedGroups();
      selectedGroups.set(cur.includes(entry.id) ? cur.filter((x) => x !== entry.id) : [...cur, entry.id]);
    } else {
      const cur = selectedItems();
      selectedItems.set(cur.includes(entry.key) ? cur.filter((x) => x !== entry.key) : [...cur, entry.key]);
    }
  };
  const selectAllShelf = () => {
    const entries = (state().shelfEntries ?? []).filter(localShelfEntry);
    const total = selectedGroups().length + selectedItems().length;
    if (total === entries.length) {
      selectedGroups.set([]);
      selectedItems.set([]);
    } else {
      selectedGroups.set(entries.filter((e): e is Extract<ShelfEntry, { kind: "group" }> => e.kind === "group").map((e) => e.id));
      selectedItems.set(entries.filter((e): e is Extract<ShelfEntry, { kind: "book" }> => e.kind === "book").map((e) => e.key));
    }
  };
  const runBatch = async (action: "pin" | "move" | "newGroup" | "rename" | "delete") => {
    const done = await call("novels.shelfBatchAction", {
      action,
      groupIds: selectedGroups(),
      itemKeys: selectedItems(),
    }, { timeout: 0 });
    if (done) {
      editMode.set(false);
      selectedGroups.set([]);
      selectedItems.set([]);
    }
  };

  return (
    <View style={{ flex: 1, backgroundColor: theme().paper }}>
      <If when={(isToday() || isDiscover()) && state().switching}>
        <View style={{ flex: 1, alignItems: "center", justifyContent: "center" }}>
          <Text accessibilityLiveRegion="polite" style={{ color: theme().text, fontSize: 16 }}>正在连接实例…</Text>
        </View>
      </If>
      <If when={(isToday() || isDiscover()) && !state().switching && !state().address}>
        <Welcome theme={theme()} ink={state().ink} connect={() => navigate("settings")} />
      </If>
      <If when={isToday() && !state().switching && !!state().address}>
        <Today nextRandom={() => call("novels.navigate", "nextRandom")} theme={theme()} state={state()} refresh={() => navigate("today")} signIn={() => web("signIn")}
          filter={todayFilter()} select={todayFilter.set}
          online={() => web("home")} discover={() => navigate("discover")} open={(id) => call("novels.openDiscovery", id)} />
      </If>
      <If when={isDiscover() && !state().switching && !!state().address}>
        <Discover theme={theme()} state={state()} query={query()} setQuery={query.set}
          search={(params) => call("novels.search", params)} page={(page) => call("novels.searchPage", page)}
          settings={() => web("searchSettings")}
          signIn={() => web("signIn")} online={() => web("home")} open={(id) => call("novels.openDiscovery", id)} />
      </If>
      <If when={state().screen === "files"}>
        <FileList theme={theme()} state={state()} connect={() => navigate("settings")} signIn={() => web("signIn")}
          visit={(path) => call("novels.directory", path)} more={() => call("novels.moreFiles")}
          open={(path) => call("novels.openFile", path)} />
      </If>
      <If when={state().screen === "leaderboard"}>
        <Page>
          <Heading theme={theme()}>排行榜</Heading>
          <TextNotice theme={theme()}>连接实例后即可查看阅读排行榜。</TextNotice>
          <Action label="连接实例" primary theme={theme()} onPress={() => navigate("settings")} />
        </Page>
      </If>
      <If when={state().screen === "shelf"}>
        <Bookshelf theme={theme()} ink={state().ink} state={state()}
          editMode={editMode()} selectedGroups={selectedGroups()} selectedItems={selectedItems()}
          onToggleEdit={() => { editMode.set(!editMode()); selectedGroups.set([]); selectedItems.set([]); }}
          onSelectAll={selectAllShelf} onToggleSelect={toggleSelectEntry}
          onOpenGroup={(id) => call("novels.openShelfGroup", id)}
          onCreateGroup={() => call("novels.createShelfGroup")}
          onSort={() => call("novels.shelfSort")}
          onGroupMenu={() => call("novels.shelfGroupMenu")}
          onItemMenu={(entry) => call("novels.shelfItemMenu", entry.kind === "group"
            ? { kind: "group", id: entry.id } : { kind: "book", key: entry.key })}
          onOpenBook={open} onRetry={() => navigate("shelf")} signIn={() => web("signIn")}
          onAnalysis={() => navigate("analysis")} onDiscover={() => navigate("discover")} />
      </If>
      <If when={state().screen === "history" || state().screen === "search_history"}>
        <HistoryPage theme={theme()} state={state()} navigate={navigate} web={web}
          replay={(params) => { query.set(params.query); call("novels.search", params); }} open={open} manage={manage} />
      </If>
      <If when={state().screen === "more"}>
        <More theme={theme()} state={state()} checkUpdates={() => call("novels.checkUpdates")}
          words={() => web("words")} navigate={navigate}
          online={() => web("online")} account={() => web("account")} />
      </If>
      <If when={state().screen === "analysis"}>
        <Analysis theme={theme()} state={state()} />
      </If>
      <If when={state().screen === "settings"}>
        <Settings theme={theme()} state={state()} checkUpdates={() => call("novels.checkUpdates")}
          cancel={() => navigate("cancelSettings")} home={() => web("home")} />
      </If>
      <If when={isText() || isWeb()}>
        <Document style={{ flex: 1 }} />
      </If>
      <If when={state().opening}>
        <Text accessibilityLiveRegion="polite" style={{
          fontSize: 14, color: theme().text, backgroundColor: theme().panel, padding: 10,
          borderTopWidth: 1, borderTopColor: theme().border,
        }}>{state().opening}</Text>
      </If>
      <If when={!isReading() && !!commandError()}>
        <View style={{
          flexDirection: "row", alignItems: "center", gap: 8, paddingHorizontal: 10, paddingVertical: 6,
          backgroundColor: theme().chrome, borderTopWidth: 1, borderTopColor: theme().border,
        }}>
          <Text role="alert" style={{ flex: 1, minWidth: 0, fontSize: 13, color: theme().error }}>{commandError()}</Text>
          <SearchLink theme={theme()} label="关闭" press={() => commandError.set("")} />
        </View>
      </If>
      <If when={!isReading()}>
        <If when={state().screen === "shelf" && editMode()} else={
          <View role="tablist" style={{
            flexDirection: "row", gap: 2, paddingHorizontal: 8, paddingVertical: 5,
            borderTopWidth: 1, borderTopColor: theme().border, backgroundColor: theme().chrome,
          }}>
            {tabs.map((tab) => (
              <Button role="tab" accessibilityLabel={tab.title}
                selected={state().tab === tab.name} onPress={() => navigate(tab.name)}
                activeStyle={{ backgroundColor: theme().pressed }}
                selectedStyle={{ backgroundColor: theme().selected }}
                style={{ flex: 1, minHeight: 54, alignItems: "center", justifyContent: "center", gap: 3, borderRadius: 10 }}>
                <Image src={tab.icon}
                  style={{ width: 22, height: 22, tintColor: state().tab === tab.name ? theme().accent : theme().muted }} />
                <Text style={{
                  fontSize: 11, color: state().tab === tab.name ? theme().accent : theme().muted,
                  fontWeight: state().tab === tab.name ? "700" : "400",
                }}>{tab.title}</Text>
              </Button>
            ))}
          </View>
        }>
          {(() => {
            const hasSelection = () => selectedGroups().length + selectedItems().length > 0;
            const canRename = () => selectedGroups().length === 1 && selectedItems().length === 0;
            const deleteLabel = () => selectedItems().length === 0 && selectedGroups().length > 0 ? "解散" : "删除";
            return (
              <View style={{
                flexDirection: "row", paddingHorizontal: 6, paddingVertical: 6,
                borderTopWidth: 1, borderTopColor: theme().border, backgroundColor: theme().chrome,
              }}>
                <Button accessibilityLabel="置顶" disabled={!hasSelection()} onPress={() => runBatch("pin")}
                  activeStyle={{ backgroundColor: theme().pressed }}
                  style={{ flex: 1, minHeight: 52, alignItems: "center", justifyContent: "center", borderRadius: 8 }}>
                  <Text style={{ fontSize: 13, fontWeight: "600", color: hasSelection() ? theme().text : theme().disabled }}>置顶</Text>
                </Button>
                <Button accessibilityLabel="移动至" disabled={!hasSelection()} onPress={() => runBatch("move")}
                  activeStyle={{ backgroundColor: theme().pressed }}
                  style={{ flex: 1, minHeight: 52, alignItems: "center", justifyContent: "center", borderRadius: 8 }}>
                  <Text style={{ fontSize: 13, fontWeight: "600", color: hasSelection() ? theme().text : theme().disabled }}>移动至</Text>
                </Button>
                <Button accessibilityLabel="新建分组" onPress={() => runBatch("newGroup")}
                  activeStyle={{ backgroundColor: theme().pressed }}
                  style={{ flex: 1, minHeight: 52, alignItems: "center", justifyContent: "center", borderRadius: 8 }}>
                  <Text style={{ fontSize: 13, fontWeight: "600", color: theme().text }}>新建分组</Text>
                </Button>
                <Button accessibilityLabel="重命名" disabled={!canRename()} onPress={() => runBatch("rename")}
                  activeStyle={{ backgroundColor: theme().pressed }}
                  style={{ flex: 1, minHeight: 52, alignItems: "center", justifyContent: "center", borderRadius: 8 }}>
                  <Text style={{ fontSize: 13, fontWeight: "600", color: canRename() ? theme().text : theme().disabled }}>重命名</Text>
                </Button>
                <Button accessibilityLabel={deleteLabel()} disabled={!hasSelection()} onPress={() => runBatch("delete")}
                  activeStyle={{ backgroundColor: theme().pressed }}
                  style={{ flex: 1, minHeight: 52, alignItems: "center", justifyContent: "center", borderRadius: 8 }}>
                  <Text style={{ fontSize: 13, fontWeight: "600", color: hasSelection() ? theme().error : theme().disabled }}>
                    {deleteLabel()}
                  </Text>
                </Button>
              </View>
            );
          })()}
        </If>
      </If>
    </View>
  );
}

mount(App);
