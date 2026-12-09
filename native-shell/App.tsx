import { host, Image, mount, nativeComponent, Scroll, signal, Text, View } from "nsh";
import { Button, Input } from "nsh/base";
import type { JSX, ViewStyle } from "nsh";

import mark from "./assets/novels.svg";
import onlineIcon from "./assets/online.svg";
import shelfIcon from "./assets/shelf.svg";
import settingsIcon from "./assets/settings.svg";

type Tab = "online" | "shelf" | "settings";
type Book = { id: string; name: string };
type State = {
  screen: Tab | "text";
  address: string;
  ink: boolean;
  switching: boolean;
  readingOnline: boolean;
  books?: Book[];
  shelfError?: boolean;
  title?: string;
  page?: number;
  canTurnBack?: boolean;
  canTurnForward?: boolean;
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
  { name: "online", title: "在线", icon: onlineIcon },
  { name: "shelf", title: "离线书库", icon: shelfIcon },
  { name: "settings", title: "设置", icon: settingsIcon },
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

function Shelf(props: {
  theme: Theme;
  books: Book[];
  error: boolean;
  online: () => void;
  open: (id: string) => void;
  manage: (id: string) => void;
}) {
  return (
    <Scroll style={{ flex: 1 }} contentStyle={{ alignItems: "center" }}>
      <View style={{ ...pageColumn, gap: 12 }}>
        <Text role="header" style={{ fontSize: 28, fontWeight: "700", color: props.theme.text }}>离线书库</Text>
        <If when={!props.error} else={<Text role="alert" style={{ color: props.theme.error }}>无法读取下载书目。</Text>}>
          <Text style={{ fontSize: 14, color: props.theme.muted, marginBottom: 6 }}>
            {props.books.length ? "已下载 " + props.books.length + " 本 · 保存在此设备" : "将喜欢的书保存下来，随时阅读。"}
          </Text>
          <If when={props.books.length === 0}>
            <View style={{
              alignItems: "center", padding: 24, paddingVertical: 30, gap: 14, borderRadius: 12,
              borderWidth: 1, borderColor: props.theme.border, backgroundColor: props.theme.panel,
            }}>
              <Image src={shelfIcon} style={{ width: 32, height: 32, tintColor: props.theme.accent }} />
              <Text style={{ fontSize: 18, fontWeight: "700", color: props.theme.text }}>书库还是空的</Text>
              <Text style={{ fontSize: 14, color: props.theme.muted, textAlign: "center" }}>
                打开在线书籍后，选择「下载原件」即可在这里阅读。
              </Text>
              <Action label="前往在线实例" theme={props.theme} onPress={props.online} />
            </View>
          </If>
          <Each of={props.books} key={(book) => book.id}>
            {(book) => (
              <View style={{
                flexDirection: "row", alignItems: "center", gap: 8, padding: 8, borderRadius: 12,
                borderWidth: 1, borderColor: props.theme.border, backgroundColor: props.theme.chrome,
              }}>
                <Button accessibilityLabel={"打开 " + book().name} onPress={() => props.open(book().id)}
                  activeStyle={{ backgroundColor: props.theme.pressed }}
                  style={{ flex: 1, minHeight: 48, padding: 8, borderRadius: 8, justifyContent: "center" }}>
                  <Text style={{ fontSize: 15, numberOfLines: 2, color: props.theme.text }}>{book().name}</Text>
                </Button>
                <Action label="管理" minWidth={64} theme={props.theme} onPress={() => props.manage(book().id)} />
              </View>
            )}
          </Each>
        </If>
      </View>
    </Scroll>
  );
}

function Settings(props: {
  theme: Theme;
  address: string;
  ink: boolean;
  cancel: () => void;
  home: () => void;
}) {
  const address = signal(props.address);
  const enabled = signal(props.ink);
  const error = signal("");
  const saving = signal(false);
  const save = async () => {
    if (saving()) return;
    saving.set(true);
    try {
      await host.call("novels.saveSettings", { address: address(), ink: enabled() });
    } catch (cause) {
      error.set(cause instanceof Error ? cause.message : "无法保存设置。");
    } finally {
      saving.set(false);
    }
  };

  return (
    <Scroll style={{ flex: 1 }} contentStyle={{ alignItems: "center" }}>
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
        <View role="checkbox" accessibilityLabel="墨水屏模式 · 高对比灰阶"
          accessibilityState={{ checked: enabled() }}
          onPress={() => enabled.set(!enabled())}
          activeStyle={{ backgroundColor: props.theme.pressed }}
          style={{
            flexDirection: "row", alignItems: "center", gap: 12, marginVertical: 8, padding: 12,
            minHeight: 48, borderRadius: 8, borderWidth: 1, borderColor: props.theme.border,
            backgroundColor: props.theme.chrome,
          }}>
          <View style={{
            width: 22, height: 22, borderWidth: 1, borderRadius: 4,
            borderColor: props.theme.accent, backgroundColor: enabled() ? props.theme.accent : props.theme.chrome,
            alignItems: "center", justifyContent: "center",
          }}>
            <If when={enabled()}>
              <Text style={{ color: props.theme.onAccent, fontSize: 14 }}>✓</Text>
            </If>
          </View>
          <Text style={{ color: props.theme.text, fontSize: 15, flex: 1 }}>墨水屏模式 · 高对比灰阶</Text>
        </View>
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

function ActionBar(props: { theme: Theme; children: JSX.Element }) {
  return (
    <View style={{
      flexDirection: "row", alignItems: "center", gap: 6, paddingHorizontal: 12, paddingVertical: 6,
      backgroundColor: props.theme.chrome,
    }}>{props.children}</View>
  );
}

function App() {
  const state = signal(host.params as unknown as State);
  host.on<State>("novels.state", state.set);
  const commandError = signal("");
  async function call(name: string, data?: string | number) {
    commandError.set("");
    try {
      await host.call(name, data);
    } catch (cause) {
      commandError.set(cause instanceof Error ? cause.message : "操作失败，请重试。");
    }
  }
  const navigate = (tab: Tab | "cancelSettings") => call("novels.navigate", tab);
  const theme = () => state().ink ? ink : color;
  const selected = () => state().screen === "text" ? "shelf" : state().screen;
  const isOnline = () => state().screen === "online";
  const isText = () => state().screen === "text";
  const previous = () => call("novels.turn", -1);
  const next = () => call("novels.turn", 1);

  return (
    <View style={{ flex: 1, backgroundColor: theme().paper }}>
      <If when={isOnline() && state().switching}>
        <View style={{ flex: 1, alignItems: "center", justifyContent: "center" }}>
          <Text accessibilityLiveRegion="polite" style={{ color: theme().text, fontSize: 16 }}>正在连接实例…</Text>
        </View>
      </If>
      <If when={isOnline() && !state().switching && !state().address}>
        <Welcome theme={theme()} ink={state().ink} connect={() => navigate("settings")} />
      </If>
      <If when={state().screen === "shelf"}>
        <Shelf theme={theme()} books={state().books ?? []} error={!!state().shelfError} online={() => navigate("online")}
          open={(id) => call("novels.openBook", id)} manage={(id) => call("novels.manageBook", id)} />
      </If>
      <If when={state().screen === "settings"}>
        <Settings theme={theme()} address={state().address} ink={state().ink}
          cancel={() => navigate("cancelSettings")} home={() => call("novels.instanceHome")} />
      </If>
      <If when={isText()}>
        <Text role="header" style={{ fontSize: 16, numberOfLines: 1, fontWeight: "700", color: theme().text,
          paddingHorizontal: 18, paddingTop: 9, paddingBottom: 8 }}>{state().title}</Text>
      </If>
      <If when={isText() || (isOnline() && !state().switching && !!state().address)}>
        <Document style={{ flex: 1 }} />
      </If>
      <If when={isText()}>
        <ActionBar theme={theme()}>
          <Action theme={theme()} label="上一页" onPress={previous} fill disabled={!state().canTurnBack} />
          <Text accessibilityLiveRegion="polite" style={{ flex: 1, textAlign: "center", fontSize: 14, color: theme().text }}>
            {state().page ? "第 " + state().page + " 页" : ""}
          </Text>
          <Action theme={theme()} label="下一页" onPress={next} fill disabled={!state().canTurnForward} />
        </ActionBar>
      </If>
      <If when={isOnline() && state().readingOnline}>
        <ActionBar theme={theme()}>
          <If when={state().ink}>
            <Action theme={theme()} label="上一页" onPress={previous} fill />
            <Action theme={theme()} label="下一页" onPress={next} fill />
          </If>
          <Action theme={theme()} label="下载原件" onPress={() => call("novels.download")} fill />
        </ActionBar>
      </If>
      <If when={commandError()}>
        <Text role="alert" style={{ color: theme().error, padding: 8 }}>{commandError()}</Text>
      </If>
      <View role="tablist" style={{
        flexDirection: "row", gap: 4, paddingHorizontal: 16, paddingVertical: 6, backgroundColor: theme().chrome,
      }}>
        {tabs.map((tab) => (
          <Button role="tab" accessibilityLabel={tab.title}
            selected={selected() === tab.name} disabled={state().switching && tab.name !== "shelf"}
            onPress={() => navigate(tab.name)}
            activeStyle={{ backgroundColor: theme().pressed }} selectedStyle={{ backgroundColor: theme().selected }}
            style={{ flex: 1, minHeight: 64, alignItems: "center", justifyContent: "center", gap: 3, borderRadius: 12 }}>
            <Image src={tab.icon}
              style={{ width: 22, height: 22, tintColor: selected() === tab.name ? theme().accent : theme().muted }} />
            <Text style={{
              fontSize: 12, color: selected() === tab.name ? theme().accent : theme().muted,
              fontWeight: selected() === tab.name ? "700" : "400",
            }}>{tab.title}</Text>
          </Button>
        ))}
      </View>
    </View>
  );
}

mount(App);
