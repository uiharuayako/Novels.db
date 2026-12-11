import { effect, host, Image, Keyboard, mount, nativeComponent, Scroll, signal, Text, View } from "nsh";
import { Button, Input } from "nsh/base";
import type { JSX, ViewStyle } from "nsh";

import mark from "./assets/novels.svg";
import discoverIcon from "./assets/discover.svg";
import filesIcon from "./assets/files.svg";
import leaderboardIcon from "./assets/leaderboard.svg";
import shelfIcon from "./assets/shelf.svg";
import historyIcon from "./assets/history.svg";
import moreIcon from "./assets/more.svg";

type Tab = "discover" | "files" | "leaderboard" | "shelf" | "history" | "more";
type Book = { id: string; name: string; opened: number; reads: number };
type ShelfPreview = { kind: "group" | "book"; title: string; subtitle: string; format: string };
type ShelfEntry =
  | {
      kind: "group";
      id: string;
      name: string;
      pinned: boolean;
      itemCount: number;
      subgroupCount: number;
      previews: ShelfPreview[];
    }
  | {
      kind: "book";
      key: string;
      openBookId: string;
      title: string;
      folderName: string;
      lastFileName: string;
      format: string;
      bookCount: number;
      progress: number;
      opened: number;
      pinned: boolean;
      detail: string;
    };
type SearchHit = { key: string; title: string; format: string; snippet: string; document: string; preview: string };
type Crumb = { name: string; path: string };
type ShelfCrumb = { id: string; name: string };
type FileEntry = { name: string; path: string; kind: "directory" | "file"; format: string; supported: boolean; unavailable: string };
type State = {
  screen: Tab | "settings" | "analysis" | "web" | "text";
  tab: Tab;
  address: string;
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
  downloadTotal?: number;
  shelfError?: boolean;
  searchQuery?: string;
  searchItems?: SearchHit[];
  searchLoading?: boolean;
  searchSubmitted?: boolean;
  searchError?: string;
  searchMore?: boolean;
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
  { name: "discover", title: "发现", icon: discoverIcon },
  { name: "files", title: "文件", icon: filesIcon },
  { name: "leaderboard", title: "排行榜", icon: leaderboardIcon },
  { name: "shelf", title: "书架", icon: shelfIcon },
  { name: "history", title: "历史", icon: historyIcon },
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

function Row(props: {
  theme: Theme; title: string; detail?: string; onPress: () => void; disabled?: boolean;
  roleLabel?: string;
}) {
  return (
    <Button accessibilityLabel={props.roleLabel ?? props.title} onPress={props.onPress} disabled={props.disabled}
      activeStyle={{ backgroundColor: props.theme.pressed }}
      style={{
        gap: 4, minHeight: 52, paddingHorizontal: 13, paddingVertical: 10, borderRadius: 8,
        backgroundColor: props.theme.chrome, justifyContent: "center", flexShrink: 1,
      }}>
      <Text style={{ fontSize: 15, fontWeight: "600", numberOfLines: 2, color: props.theme.text }}>{props.title}</Text>
      <If when={props.detail}>
        <Text style={{ fontSize: 13, lineHeight: 19, numberOfLines: 3, color: props.theme.muted }}>{props.detail}</Text>
      </If>
    </Button>
  );
}

function Entry(props: {
  theme: Theme; title: string; detail?: string; onPress: () => void; disabled?: boolean;
}) {
  return (
    <View style={{ borderWidth: 1, borderRadius: 9, borderColor: props.theme.border }}>
      <Row theme={props.theme} title={props.title} detail={props.detail} onPress={props.onPress} disabled={props.disabled} />
    </View>
  );
}

function Discover(props: {
  theme: Theme; state: State; query: string; setQuery: (text: string) => void; search: () => void;
  more: () => void; signIn: () => void; online: () => void; open: (id: string) => void;
}) {
  return (
    <Page>
      <Heading theme={props.theme}>发现</Heading>
      <View style={{ flexDirection: "row", alignItems: "stretch", gap: 8 }}>
        <Input accessibilityLabel="搜索书库" placeholder="搜索书名或正文" value={props.query}
          onChange={({ value }) => props.setQuery(value)} onSubmit={props.search} returnKeyType="search"
          maxLength={4096} autoCapitalize="none" autoCorrect={false}
          style={{
            flex: 1, minWidth: 0, minHeight: 48, paddingHorizontal: 12, fontSize: 15,
            borderWidth: 1, borderRadius: 8, borderColor: props.theme.border, color: props.theme.text,
            placeholderColor: props.theme.muted, backgroundColor: props.theme.chrome,
          }} />
        <Action label="搜索" theme={props.theme} primary onPress={props.search} disabled={props.state.searchLoading} />
      </View>
      <Action label="网页发现" theme={props.theme} onPress={props.online} />
      <If when={props.state.loginRequired}>
        <Action label="登录实例" theme={props.theme} onPress={props.signIn} />
      </If>
      <If when={props.state.searchLoading}>
        <TextNotice theme={props.theme}>正在搜索…</TextNotice>
      </If>
      <If when={props.state.searchError}>
        <TextNotice theme={props.theme} error>{props.state.searchError ?? ""}</TextNotice>
      </If>
      <If when={props.state.searchSubmitted && !props.state.searchLoading && !props.state.searchError && !props.state.searchItems?.length}>
        <TextNotice theme={props.theme}>没有找到匹配的书目。</TextNotice>
      </If>
      <Each of={props.state.searchItems ?? []} key={(item) => item.key}>
        {(item) => (
          <Entry theme={props.theme} title={item().title}
            detail={[item().format.toUpperCase(), item().preview ? "仅在线预览" : item().document ? "" : "此书目不可在 App 内打开",
              item().snippet].filter(Boolean).join(" · ")}
            disabled={!!props.state.opening || (!item().document && !item().preview)}
            onPress={() => props.open(item().document || item().preview)} />
        )}
      </Each>
      <If when={props.state.searchMore}>
        <Action label="加载更多结果" theme={props.theme} onPress={props.more} disabled={props.state.searchLoading} />
      </If>
    </Page>
  );
}

function FileList(props: {
  theme: Theme; state: State; connect: () => void; signIn: () => void; visit: (path: string) => void;
  more: () => void; open: (path: string) => void;
}) {
  return (
    <Page>
      <Heading theme={props.theme}>文件</Heading>
      <If when={!props.state.address}>
        <TextNotice theme={props.theme}>连接实例后即可浏览文库文件。</TextNotice>
        <Action label="连接实例" theme={props.theme} primary onPress={props.connect} />
      </If>
      <If when={props.state.loginRequired}>
        <Action label="登录实例" theme={props.theme} onPress={props.signIn} />
      </If>
      <If when={props.state.directoryLoading}>
        <TextNotice theme={props.theme}>正在加载目录…</TextNotice>
      </If>
      <If when={props.state.directoryError}>
        <TextNotice theme={props.theme} error>{props.state.directoryError ?? ""}</TextNotice>
        <Action label="刷新目录" theme={props.theme} onPress={() => props.visit(props.state.directoryPath ?? "")} />
      </If>
      <If when={props.state.directoryTitle}>
        <Text style={{ fontSize: 17, fontWeight: "700", color: props.theme.text }}>{props.state.directoryTitle}</Text>
        <If when={(props.state.directoryCrumbs?.length ?? 0) > 1}>
          <TextNotice theme={props.theme}>{props.state.directoryCrumbs?.map((crumb) => crumb.name).join(" / ") ?? ""}</TextNotice>
          <Action label="上一级" theme={props.theme}
            onPress={() => props.visit(props.state.directoryCrumbs?.at(-2)?.path ?? "")} />
        </If>
        <If when={!props.state.directoryItems?.length && !props.state.directoryLoading && !props.state.directoryMore}>
          <TextNotice theme={props.theme}>此目录没有可显示的项目。</TextNotice>
        </If>
        <Each of={props.state.directoryItems ?? []} key={(item) => item.path + "|" + item.name}>
          {(item) => (
            <Entry theme={props.theme} title={item().name}
              detail={item().unavailable || (item().kind === "directory" ? "文件夹" : item().supported ?
                item().format.toUpperCase() : "此文件暂不支持阅读")}
              disabled={!!item().unavailable || (item().kind === "file" && (!item().supported || !!props.state.opening))}
              onPress={() => item().kind === "directory" ? props.visit(item().path) : props.open(item().path)} />
          )}
        </Each>
        <If when={props.state.directoryMore}>
          <Action label="加载更多文件" theme={props.theme} onPress={props.more}
            disabled={props.state.directoryLoading || !!props.state.directoryError} />
        </If>
      </If>
    </Page>
  );
}

function formatDate(timestamp: number) {
  const local = new Date(timestamp);
  const twoDigits = (number: number) => String(number).padStart(2, "0");
  return local.getFullYear() + "-" + twoDigits(local.getMonth() + 1) + "-" + twoDigits(local.getDate())
    + " " + twoDigits(local.getHours()) + ":" + twoDigits(local.getMinutes());
}

function BookRows(props: {
  theme: Theme; books: Book[]; history?: boolean; open: (id: string) => void; manage: (id: string) => void;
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
              detail={props.history ? formatDate(book().opened) + " · " + book().reads + " 次" : undefined}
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
  onAnalysis: () => void;
  onDiscover: () => void;
}) {
  const entries = () => props.state.shelfEntries ?? [];
  const inSubgroup = () => !!(props.state.shelfGroupId ?? "");
  const totalSelected = () => props.selectedGroups.length + props.selectedItems.length;
  const allSelected = () => entries().length > 0 && totalSelected() === entries().length;
  const isSelected = (entry: ShelfEntry) => entry.kind === "group"
    ? props.selectedGroups.includes(entry.id)
    : props.selectedItems.includes(entry.key);
  const coverSubtitle = (entry: Extract<ShelfEntry, { kind: "book" }>) => {
    if (entry.progress >= 0) {
      const pct = "已读" + entry.progress.toFixed(1) + "%";
      return entry.bookCount > 1 ? pct + " · " + entry.bookCount + "本" : pct;
    }
    return entry.bookCount > 1 ? "共" + entry.bookCount + "本" : "未读";
  };

  return (
    <Scroll style={{ flex: 1 }} contentStyle={{ alignItems: "center" }}
      keyboardShouldPersistTaps="handled" keyboardDismissMode="on-drag">
      <View style={{ width: "100%", maxWidth: 680, paddingHorizontal: 16, paddingTop: 18, paddingBottom: 24, gap: 14 }}>
        <If when={!props.editMode} else={
          <View style={{ flexDirection: "row", alignItems: "center", justifyContent: "space-between", minHeight: 40 }}>
            <Button accessibilityLabel={allSelected() ? "取消全选" : "全选"} onPress={props.onSelectAll}
              style={{ paddingHorizontal: 6, paddingVertical: 8 }}>
              <Text style={{ fontSize: 15, color: props.theme.accent, fontWeight: "600" }}>
                {allSelected() ? "取消全选" : "全选"}
              </Text>
            </Button>
            <Text style={{ fontSize: 17, fontWeight: "700", color: props.theme.text }}>
              {totalSelected() > 0 ? "已选 " + totalSelected() + " 项" : "选择书籍"}
            </Text>
            <Button accessibilityLabel="完成" onPress={props.onToggleEdit}
              style={{ paddingHorizontal: 6, paddingVertical: 8 }}>
              <Text style={{ fontSize: 15, color: props.theme.accent, fontWeight: "700" }}>完成</Text>
            </Button>
          </View>
        }>
          <View style={{ gap: 10 }}>
            <View style={{ flexDirection: "row", alignItems: "center", justifyContent: "space-between", gap: 8 }}>
              <View style={{ flexDirection: "row", alignItems: "center", gap: 8, flex: 1, minWidth: 0 }}>
                <If when={inSubgroup()}>
                  <Button accessibilityLabel="返回上一级" onPress={() => {
                    const crumbs = props.state.shelfCrumbs ?? [];
                    const parent = crumbs.length >= 2 ? crumbs[crumbs.length - 2].id : "";
                    props.onOpenGroup(parent);
                  }} activeStyle={{ backgroundColor: props.theme.pressed }}
                    style={{
                      minWidth: 34, minHeight: 34, borderRadius: 17, alignItems: "center", justifyContent: "center",
                      backgroundColor: props.theme.chrome, borderWidth: 1, borderColor: props.theme.border,
                    }}>
                    <Text style={{ fontSize: 18, fontWeight: "700", color: props.theme.text }}>‹</Text>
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
                    paddingHorizontal: 10, paddingVertical: 6, borderRadius: 16,
                    borderWidth: 1, borderColor: props.theme.border, backgroundColor: props.theme.chrome,
                  }}>
                  <Text style={{ fontSize: 12.5, fontWeight: "600", color: props.theme.text }}>
                    {inSubgroup() ? "+ 子分组" : "+ 分组"}
                  </Text>
                </Button>
                <If when={inSubgroup()}>
                  <Button accessibilityLabel="文件夹操作" onPress={props.onGroupMenu}
                    activeStyle={{ backgroundColor: props.theme.pressed }}
                    style={{
                      paddingHorizontal: 10, paddingVertical: 6, borderRadius: 16,
                      borderWidth: 1, borderColor: props.theme.border, backgroundColor: props.theme.chrome,
                    }}>
                    <Text style={{ fontSize: 12.5, fontWeight: "600", color: props.theme.text }}>管理</Text>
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
                        style={{ paddingHorizontal: 4, paddingVertical: 2 }}>
                        <Text style={{
                          fontSize: 12.5,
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
                  paddingHorizontal: 12, paddingVertical: 6, borderRadius: 16,
                  backgroundColor: props.theme.panel, borderWidth: 1, borderColor: props.theme.border,
                }}>
                <Text style={{ fontSize: 12, color: props.theme.muted }}>
                  {"累计打开 " + (props.state.readingTotal ?? 0) + " 次 · 共 " + (props.state.shelfTotalBooks ?? 0) + " 本 ▸"}
                </Text>
              </Button>
              <View style={{ flexDirection: "row", alignItems: "center", gap: 10 }}>
                <Button accessibilityLabel="排序" onPress={props.onSort} style={{ paddingHorizontal: 4, paddingVertical: 4 }}>
                  <Text style={{ fontSize: 13.5, color: props.theme.text }}>
                    {props.state.shelfSort === "name" ? "名称 ▾" : "排序 ▾"}
                  </Text>
                </Button>
                <View style={{ width: 1, height: 12, backgroundColor: props.theme.border }} />
                <Button accessibilityLabel="编辑书架" onPress={props.onToggleEdit}
                  disabled={entries().length === 0} style={{ paddingHorizontal: 4, paddingVertical: 4 }}>
                  <Text style={{
                    fontSize: 13.5, fontWeight: "600",
                    color: entries().length === 0 ? props.theme.disabled : props.theme.text,
                  }}>编辑</Text>
                </Button>
              </View>
            </View>
          </View>
        </If>

        <If when={!props.state.shelfError} else={<TextNotice theme={props.theme} error>无法读取下载书目。</TextNotice>}>
          <If when={entries().length === 0}>
            <View style={{
              alignItems: "center", padding: 24, paddingVertical: 34, gap: 14, borderRadius: 12,
              borderWidth: 1, borderColor: props.theme.border, backgroundColor: props.theme.panel,
            }}>
              <Image src={shelfIcon} style={{ width: 32, height: 32, tintColor: props.theme.accent }} />
              <Text style={{ fontSize: 18, fontWeight: "700", color: props.theme.text }}>
                {inSubgroup() ? "此文件夹还是空的" : "书架还是空的"}
              </Text>
              <Text style={{ fontSize: 14, color: props.theme.muted, textAlign: "center" }}>
                {inSubgroup()
                  ? "长按任意书目或使用书架「编辑 → 移动至」把书籍放入此文件夹，也可在此新建子分组。"
                  : "点开一本可下载的书，App 会保存原件并打开。"}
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
                  return (
                    <Button
                      accessibilityLabel={entry().kind === "group"
                        ? (entry() as Extract<ShelfEntry, { kind: "group" }>).name
                        : (entry() as Extract<ShelfEntry, { kind: "book" }>).title}
                      onPress={() => {
                        if (props.editMode) props.onToggleSelect(entry());
                        else if (entry().kind === "group") props.onOpenGroup((entry() as Extract<ShelfEntry, { kind: "group" }>).id);
                        else props.onOpenBook((entry() as Extract<ShelfEntry, { kind: "book" }>).openBookId);
                      }}
                      onLongPress={() => {
                        if (!props.editMode) props.onItemMenu(entry());
                      }}
                      activeStyle={{ opacity: 0.82 }}
                      style={{ gap: 7 }}
                    >
                      <If when={entry().kind === "group"} else={
                        (() => {
                          const b = () => entry() as Extract<ShelfEntry, { kind: "book" }>;
                          return (
                            <View style={{
                              width: "100%", aspectRatio: "3 / 4", borderRadius: 8,
                              borderWidth: 1, borderColor: selected() ? props.theme.accent : props.theme.border,
                              backgroundColor: props.theme.chrome, padding: 9, justifyContent: "space-between",
                              boxShadow: props.ink ? undefined : [{ x: 0, y: 2, blur: 6, color: "#00000012" }],
                            }}>
                              <View style={{ gap: 6 }}>
                                <View style={{ flexDirection: "row", alignItems: "center", justifyContent: "space-between", gap: 4 }}>
                                  <If when={b().pinned || b().progress >= 99.5} else={<View />}>
                                    <View style={{
                                      paddingHorizontal: 5, paddingVertical: 1.5, borderRadius: 4,
                                      backgroundColor: b().pinned ? props.theme.accent : props.theme.muted,
                                    }}>
                                      <Text style={{ fontSize: 8.5, fontWeight: "700", color: props.theme.onAccent }}>
                                        {b().pinned ? "置顶" : "读完"}
                                      </Text>
                                    </View>
                                  </If>
                                  <If when={b().bookCount > 1}>
                                    <View style={{
                                      paddingHorizontal: 5, paddingVertical: 1.5, borderRadius: 4,
                                      backgroundColor: props.theme.panel, borderWidth: 1, borderColor: props.theme.border,
                                    }}>
                                      <Text style={{ fontSize: 8.5, color: props.theme.muted }}>{b().bookCount + "本"}</Text>
                                    </View>
                                  </If>
                                </View>
                                <Text style={{ fontSize: 12.5, lineHeight: 16.5, fontWeight: "700", color: props.theme.text, numberOfLines: 2 }}>
                                  {b().folderName}
                                </Text>
                                <Text style={{ fontSize: 10.5, lineHeight: 14, color: props.theme.muted, numberOfLines: 3 }}>
                                  {b().lastFileName}
                                </Text>
                              </View>
                              <Text style={{ fontSize: 10, color: props.theme.muted, textAlign: "center", numberOfLines: 1 }}>
                                {"-" + b().format + "-"}
                              </Text>
                              <If when={props.editMode}>
                                <View style={{
                                  position: "absolute", right: 6, bottom: 6, width: 22, height: 22, borderRadius: 11,
                                  borderWidth: 1.5, borderColor: selected() ? props.theme.accent : props.theme.border,
                                  backgroundColor: selected() ? props.theme.accent : props.theme.chrome,
                                  alignItems: "center", justifyContent: "center",
                                }}>
                                  <If when={selected()}>
                                    <Text style={{ fontSize: 12, fontWeight: "700", color: props.theme.onAccent }}>✓</Text>
                                  </If>
                                </View>
                              </If>
                            </View>
                          );
                        })()
                      }>
                        {(() => {
                          const g = () => entry() as Extract<ShelfEntry, { kind: "group" }>;
                          return (
                            <View style={{
                              width: "100%", aspectRatio: "3 / 4", borderRadius: 8,
                              borderWidth: 1, borderColor: selected() ? props.theme.accent : props.theme.border,
                              backgroundColor: props.theme.panel, padding: 5,
                            }}>
                              <If when={g().previews.length > 0} else={
                                <View style={{ flex: 1, alignItems: "center", justifyContent: "center" }}>
                                  <Text style={{ fontSize: 11, color: props.theme.muted }}>空文件夹</Text>
                                </View>
                              }>
                                <View style={{ display: "grid", gridTemplateColumns: "repeat(2, 1fr)", gap: 4, flex: 1 }}>
                                  <Each of={g().previews} key={(p, i) => i + ":" + p.title}>
                                    {(tile) => <ShelfTilePreview theme={props.theme} tile={tile()} />}
                                  </Each>
                                </View>
                              </If>
                              <If when={g().pinned}>
                                <View style={{
                                  position: "absolute", left: 6, top: 6, paddingHorizontal: 5, paddingVertical: 1.5,
                                  borderRadius: 4, backgroundColor: props.theme.accent,
                                }}>
                                  <Text style={{ fontSize: 8.5, fontWeight: "700", color: props.theme.onAccent }}>置顶</Text>
                                </View>
                              </If>
                              <If when={props.editMode}>
                                <View style={{
                                  position: "absolute", right: 6, bottom: 6, width: 22, height: 22, borderRadius: 11,
                                  borderWidth: 1.5, borderColor: selected() ? props.theme.accent : props.theme.border,
                                  backgroundColor: selected() ? props.theme.accent : props.theme.chrome,
                                  alignItems: "center", justifyContent: "center",
                                }}>
                                  <If when={selected()}>
                                    <Text style={{ fontSize: 12, fontWeight: "700", color: props.theme.onAccent }}>✓</Text>
                                  </If>
                                </View>
                              </If>
                            </View>
                          );
                        })()}
                      </If>

                      <View style={{ gap: 2, paddingHorizontal: 1 }}>
                        <Text style={{ fontSize: 13.5, lineHeight: 17.5, fontWeight: "600", color: props.theme.text, numberOfLines: 2 }}>
                          {entry().kind === "group"
                            ? (entry() as Extract<ShelfEntry, { kind: "group" }>).name
                            : (entry() as Extract<ShelfEntry, { kind: "book" }>).title}
                        </Text>
                        <Text style={{ fontSize: 11.5, color: props.theme.muted, numberOfLines: 1 }}>
                          {entry().kind === "group"
                            ? (() => {
                                const g = entry() as Extract<ShelfEntry, { kind: "group" }>;
                                return g.subgroupCount > 0
                                  ? g.subgroupCount + "个分组 · 共" + g.itemCount + "本"
                                  : "共" + g.itemCount + "本";
                              })()
                            : coverSubtitle(entry() as Extract<ShelfEntry, { kind: "book" }>)}
                        </Text>
                      </View>
                    </Button>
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

function HistoryPage(props: {
  theme: Theme; books: Book[]; error: boolean;
  discover: () => void; open: (id: string) => void; manage: (id: string) => void;
}) {
  return (
    <Page>
      <Heading theme={props.theme}>阅读历史</Heading>
      <TextNotice theme={props.theme}>此设备的阅读记录</TextNotice>
      <If when={!props.error} else={<TextNotice theme={props.theme} error>无法读取下载书目。</TextNotice>}>
        <If when={props.books.length === 0}>
          <View style={{
            alignItems: "center", padding: 24, paddingVertical: 30, gap: 14, borderRadius: 12,
            borderWidth: 1, borderColor: props.theme.border, backgroundColor: props.theme.panel,
          }}>
            <Image src={historyIcon} style={{ width: 32, height: 32, tintColor: props.theme.accent }} />
            <Text style={{ fontSize: 18, fontWeight: "700", color: props.theme.text }}>还没有阅读记录</Text>
            <Text style={{ fontSize: 14, color: props.theme.muted, textAlign: "center" }}>
              打开小说后，阅读记录会显示在这里。
            </Text>
            <Action label="前往发现" theme={props.theme} onPress={props.discover} />
          </View>
        </If>
        <BookRows theme={props.theme} books={props.books} history open={props.open} manage={props.manage} />
      </If>
    </Page>
  );
}

function More(props: { theme: Theme; words: () => void; analysis: () => void; settings: () => void;
                       online: () => void; account: () => void }) {
  return (
    <Page>
      <Heading theme={props.theme}>更多</Heading>
      <Entry theme={props.theme} title="词库" onPress={props.words} />
      <Entry theme={props.theme} title="阅读分析" onPress={props.analysis} />
      <Entry theme={props.theme} title="设置" onPress={props.settings} />
      <Entry theme={props.theme} title="在线功能" detail="账号书架、历史、分享和在线阅读" onPress={props.online} />
      <Entry theme={props.theme} title="实例账号" onPress={props.account} />
    </Page>
  );
}

function Analysis(props: {
  theme: Theme; state: State; showShelf: () => void; open: (id: string) => void;
}) {
  const latest = () => props.state.history?.[0];
  return (
    <Page>
      <Heading theme={props.theme}>阅读分析</Heading>
      <TextNotice theme={props.theme}>统计此设备上的成功打开次数。</TextNotice>
      <View style={{
        gap: 6, padding: 13, borderWidth: 1, borderRadius: 9, borderColor: props.theme.border,
        backgroundColor: props.theme.chrome,
      }}>
        <Text style={{ fontSize: 15, fontWeight: "600", color: props.theme.text }}>阅读次数</Text>
        <Text style={{ fontSize: 25, fontWeight: "700", color: props.theme.accent }}>{props.state.readingTotal ?? 0}</Text>
      </View>
      <Text style={{ fontSize: 15, fontWeight: "600", color: props.theme.text }}>最近阅读</Text>
      <If when={latest()} else={<TextNotice theme={props.theme}>还没有可继续阅读的书目。</TextNotice>}>
        {(book) => <Entry theme={props.theme} title={book().name} detail={formatDate(book().opened)}
          onPress={() => props.open(book().id)} />}
      </If>
      <Entry theme={props.theme} title="已下载书目"
        detail={props.state.shelfError ? "无法读取书架" : (props.state.downloadTotal ?? 0) + " 本 · 查看书架"}
        onPress={props.showShelf} />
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
  address: string;
  ink: boolean;
  volumePageKeys: boolean;
  cancel: () => void;
  home: () => void;
}) {
  const address = signal(props.address);
  const enabled = signal(props.ink);
  const volume = signal(props.volumePageKeys);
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
    <Scroll style={{ flex: 1 }} contentStyle={{ alignItems: "center" }}
      keyboardShouldPersistTaps="handled" keyboardDismissMode="on-drag">
      <View style={{ ...pageColumn, gap: 12 }}>
        <Text role="header" style={{ fontSize: 28, fontWeight: "700", color: props.theme.text }}>设置</Text>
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
          <Text role="alert" style={{ fontSize: 14, color: props.theme.error }}>{error()}</Text>
        </If>
        <Text style={{ fontSize: 14, color: props.theme.muted }}>局域网 HTTP 不加密，请仅在可信网络使用。</Text>
        <PreferenceToggle theme={props.theme} label="墨水屏模式 · 高对比灰阶"
          checked={enabled()} toggle={() => enabled.set(!enabled())} />
        <PreferenceToggle theme={props.theme} label="阅读时用音量键翻页"
          checked={volume()} toggle={() => volume.set(!volume())} />
        <View style={{ flexDirection: "row", gap: 8 }}>
          <Action label="取消" theme={props.theme} onPress={props.cancel} fill />
          <Action label="保存" theme={props.theme} onPress={save} primary fill disabled={saving()} />
        </View>
        <If when={props.address}>
          <Action label="返回实例首页" theme={props.theme} onPress={props.home} />
        </If>
      </View>
    </Scroll>
  );
}

function App() {
  const state = signal(host.params as unknown as State);
  host.on<State>("novels.state", state.set);
  const query = signal(state().searchQuery ?? "");
  let address = state().address;
  effect(() => {
    if (state().address !== address) {
      address = state().address;
      query.set(state().searchQuery ?? "");
    }
  });
  const commandError = signal("");
  const editMode = signal(false);
  const selectedGroups = signal<string[]>([]);
  const selectedItems = signal<string[]>([]);
  let lastShelfGroupId = state().shelfGroupId ?? "";
  let lastScreen = state().screen;
  effect(() => {
    const s = state();
    if (s.screen !== "shelf" || (s.shelfGroupId ?? "") !== lastShelfGroupId || s.screen !== lastScreen) {
      lastShelfGroupId = s.shelfGroupId ?? "";
      lastScreen = s.screen;
      if (s.screen !== "shelf") editMode.set(false);
      selectedGroups.set([]);
      selectedItems.set([]);
    }
  });
  async function call(name: string, data?: unknown) {
    commandError.set("");
    try {
      return await host.call(name, data);
    } catch (cause) {
      commandError.set(cause instanceof Error ? cause.message : "操作失败，请重试。");
      return undefined;
    }
  }
  const navigate = (tab: Tab | "analysis" | "settings" | "cancelSettings") => call("novels.navigate", tab);
  const web = (destination: string) => call("novels.web", destination);
  const theme = () => state().ink ? ink : color;
  const isText = () => state().screen === "text";
  const isWeb = () => state().screen === "web";
  const isDiscover = () => state().screen === "discover";
  const isReading = () => isText() || (isWeb() && state().readingOnline);
  const open = (id: string) => call("novels.openBook", id);
  const manage = (id: string) => call("novels.manageBook", id);
  const search = () => {
    Keyboard.dismiss();
    return call("novels.search", query());
  };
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
    const entries = state().shelfEntries ?? [];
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
    });
    if (done) {
      editMode.set(false);
      selectedGroups.set([]);
      selectedItems.set([]);
    }
  };

  return (
    <View style={{ flex: 1, backgroundColor: theme().paper }}>
      <If when={isDiscover() && state().switching}>
        <View style={{ flex: 1, alignItems: "center", justifyContent: "center" }}>
          <Text accessibilityLiveRegion="polite" style={{ color: theme().text, fontSize: 16 }}>正在连接实例…</Text>
        </View>
      </If>
      <If when={isDiscover() && !state().switching && !state().address}>
        <Welcome theme={theme()} ink={state().ink} connect={() => navigate("settings")} />
      </If>
      <If when={isDiscover() && !state().switching && !!state().address}>
        <Discover theme={theme()} state={state()} query={query()} setQuery={query.set}
          search={search} more={() => call("novels.moreSearch")}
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
          onOpenBook={open} onAnalysis={() => navigate("analysis")} onDiscover={() => navigate("discover")} />
      </If>
      <If when={state().screen === "history"}>
        <HistoryPage theme={theme()} books={state().history ?? []} error={!!state().shelfError}
          discover={() => navigate("discover")} open={open} manage={manage} />
      </If>
      <If when={state().screen === "more"}>
        <More theme={theme()} words={() => web("words")} analysis={() => navigate("analysis")}
          online={() => web("online")} account={() => web("account")} settings={() => navigate("settings")} />
      </If>
      <If when={state().screen === "analysis"}>
        <Analysis theme={theme()} state={state()} showShelf={() => navigate("shelf")} open={open} />
      </If>
      <If when={state().screen === "settings"}>
        <Settings theme={theme()} address={state().address} ink={state().ink} volumePageKeys={state().volumePageKeys}
          cancel={() => navigate("cancelSettings")} home={() => web("home")} />
      </If>
      <If when={isText() || isWeb()}>
        <Document style={{ flex: 1 }} />
      </If>
      <If when={state().opening}>
        <Text accessibilityLiveRegion="polite" style={{
          fontSize: 14, color: theme().text, backgroundColor: theme().panel, padding: 10,
        }}>{state().opening}</Text>
      </If>
      <If when={commandError()}>
        <Text role="alert" style={{ color: theme().error, padding: 8 }}>{commandError()}</Text>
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
                selectedStyle={state().ink ? { backgroundColor: theme().selected } : undefined}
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
