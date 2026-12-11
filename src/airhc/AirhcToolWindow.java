package airhc;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.intellij.icons.AllIcons;
import com.intellij.ide.FileIconProvider;
import com.intellij.ide.IdeTooltipManager;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.ex.FileEditorManagerEx;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.DumbAwareToggleAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.openapi.util.IconLoader;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowFactory;
import com.intellij.openapi.wm.ToolWindowManager;
import com.intellij.terminal.frontend.editor.TerminalViewVirtualFile;
import com.intellij.terminal.frontend.view.TerminalAllowedActionsProvider;
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTabsManager;
import com.intellij.ui.AnimatedIcon;
import com.intellij.ui.ClickListener;
import com.intellij.ui.ClientProperty;
import com.intellij.ui.ColorUtil;
import com.intellij.ui.DocumentAdapter;
import com.intellij.ui.JBColor;
import com.intellij.ui.JBIntSpinner;
import com.intellij.ui.PopupHandler;
import com.intellij.ui.ScrollPaneFactory;
import com.intellij.ui.SearchTextField;
import com.intellij.ui.SimpleColoredComponent;
import com.intellij.ui.SimpleListCellRenderer;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.Alarm;
import com.intellij.util.ui.EmptyIcon;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import com.intellij.util.ui.WrapLayout;

import javax.swing.Box;
import javax.swing.DefaultListModel;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.regex.Pattern;

/** Tool window "AirHerdr": herdr-core terminals as an Air-like session list, each opened as an editor tab. */
public final class AirhcToolWindow implements ToolWindowFactory, DumbAware {
  private static final String ALL = "hc.allProjects", MUTE = "airhc.mute", COLLAPSED = "airhc.collapsed", LAUNCHERS = "airhc.launchers";
  // The gear's settings, for all projects: auto-stop on, idle hours before it, sound volume in %.
  private static final String AUTOSTOP = "airhc.autostop", IDLE_HOURS = "airhc.idleHours", VOLUME = "airhc.volume";
  static final int DEFAULT_IDLE_HOURS = 12, DEFAULT_VOLUME = 40;
  private static final List<String> GROUPS = List.of("Today", "This week", "Older");
  // ponytail: Linux desktop sounds played with paplay; make the files settings when another OS or other sounds are needed.
  // Per kind: the first file that exists. Ocean (KDE) is the soft set, freedesktop the fallback.
  private static final Map<String, List<String>> SOUND_FILES = Map.of(
      "done", List.of("/usr/share/sounds/ocean/stereo/completion-success.oga", "/usr/share/sounds/freedesktop/stereo/message.oga"),
      "blocked", List.of("/usr/share/sounds/ocean/stereo/dialog-question.oga", "/usr/share/sounds/freedesktop/stereo/dialog-information.oga"));
  static final long HOUR_MS = 3_600_000L, SWEEP_MS = HOUR_MS; // hourly, the project's agents idle for the set hours are stopped
  private static final Key<Icon> TAB_ICON = Key.create("airhc.tabIcon");
  private static final Path HERDR_ICONS = Path.of(System.getProperty("user.home"), ".config/herdr-app/icons");
  private static final Map<String, Optional<Icon>> ICONS = new ConcurrentHashMap<>();
  private static final String LIST_REQUEST = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"terminal.list\",\"params\":{}}\n";

  /**
   * `app` is what the agent calls itself (else the program name); `program` is the foreground process name. `resume` is
   * set when the agent is gone but can come back: its shell is idle and has a command that resumes the conversation.
   */
  record Term(String address, String app, String program, String title, String cwd, String status, long activeMs, String parent, String resume) {}

  /**
   * A list row: a group header (String) or a session. `guides` are its tree connectors, one char per
   * nesting level ('│' ancestor continues, ' ' ancestor ended, then '├' or '└' for the row itself).
   */
  record Row(Term term, String guides, boolean parent) {}

  /** A toolbar button that opens a new session and types `command` into its shell; `icon` is a Herdr icon name. */
  record Launcher(String name, String icon, String command) {
    String save() {
      return icon + "\t" + name.replace('\t', ' ') + "\t" + command;
    }

    static Launcher load(String s) {
      var p = s.split("\t", 3);
      return new Launcher(p[1], p[0], p[2]);
    }
  }

  // ---------- hc ----------

  static String hcPath() {
    // The IDE's PATH often lacks ~/.local/bin when started from a desktop launcher.
    var local = Path.of(System.getProperty("user.home"), ".local/bin/hc");
    return Files.isExecutable(local) ? local.toString() : "hc";
  }

  static String hc(String stdin, List<String> args) throws Exception {
    var cmd = new ArrayList<>(List.of(hcPath()));
    cmd.addAll(args);
    var p = new ProcessBuilder(cmd).start();
    try (var in = p.getOutputStream()) {
      if (stdin != null) in.write(stdin.getBytes(StandardCharsets.UTF_8));
    }
    var out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    var err = new String(p.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
    if (!p.waitFor(10, TimeUnit.SECONDS)) p.destroyForcibly();
    else if (p.exitValue() == 0) return out;
    throw new Exception(err.isBlank() ? out.strip() : err.strip());
  }

  static String str(JsonObject o, String key) {
    JsonElement e = o.get(key);
    return e == null || !e.isJsonPrimitive() ? "" : e.getAsString();
  }

  static JsonObject obj(JsonObject o, String key) {
    JsonElement e = o.get(key);
    return e != null && e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
  }

  /** Parses the reply of the API's `terminal.list` (full facts: title, status, times, parent). */
  static List<Term> parse(String json) {
    var terms = new ArrayList<Term>();
    for (var e : obj(JsonParser.parseString(json).getAsJsonObject(), "result").getAsJsonArray("terminals")) {
      var o = e.getAsJsonObject();
      var status = obj(o, "status");
      var fg = obj(o, "foreground");
      var labels = obj(o, "labels");
      var state = str(status, "state");
      var pid = str(o, "pid");
      var label = str(labels, RESUME).split(" ", 2);
      var resume = state.isEmpty() && !pid.isEmpty() && pid.equals(str(fg, "pid")) && label.length == 2 ? label[1] : "";
      var program = str(fg, "name");
      var app = !str(status, "app").isEmpty() ? str(status, "app") : !resume.isEmpty() ? resume.split(" ", 2)[0] : program;
      // A stopped agent keeps its title and place: the shell left in its place would show "user@host: dir", and the stop,
      // a status change, would count as activity and lift the row to the top.
      var stopped = STOPPED_LABEL.matcher(state.isEmpty() ? str(labels, STOPPED) : "");
      stopped.matches();
      var title = !str(o, "name").isEmpty() ? str(o, "name") : !stopped.group(2).isEmpty() ? stopped.group(2) : !str(o, "title").isEmpty() ? str(o, "title") : app;
      var active = stopped.group(1) != null ? Long.parseLong(stopped.group(1))
          : o.get("status_ms") != null && o.get("status_ms").isJsonPrimitive() ? o.get("status_ms").getAsLong() : 0;
      terms.add(new Term(str(o, "address"), app, program, title, str(o, "cwd"), state, active, str(o, "parent"), resume));
    }
    return terms;
  }

  // ---------- resume after a restart ----------

  /** Label on a session a Claude launcher started: "<its shell's pid> <the command that resumes its conversation>". */
  static final String RESUME = "airhc.resume";

  /**
   * Label on a session stopped from the list: "<last activity, ms> <title>". A restart leaves it stopped, and the row
   * keeps its title and place.
   */
  static final String STOPPED = "airhc.stopped";

  static final Pattern STOPPED_LABEL = Pattern.compile("(?:(\\d{13}) )?(.*)", Pattern.DOTALL);

  /**
   * What brings back agent `name` (the foreground program) after a stop: the launcher's command from the label with the
   * conversation it is in now (`id`) swapped in, else the bare agent with `id`; null when nothing can bring it back.
   */
  static String resumeCommand(String name, String label, String id) {
    var base = label.equals(name) || label.startsWith(name + " ") ? label : null;
    if (id == null) return base; // agy's label finds its conversation itself
    return switch (name) {
      case "claude" -> (base == null ? "claude" : base.replaceFirst(" --resume \\S+$", "")) + " --resume " + id;
      case "codex" -> (base == null ? "codex" : base.replaceFirst(" resume \\S+$", "")) + " resume " + id;
      default -> base;
    };
  }

  static final Pattern CLAUDE_RESUME = Pattern.compile("^(claude(?:\\s.*)?) --resume ([0-9a-f-]{36})$");

  /**
   * Claude's resume command, or, when the conversation has no messages yet (`--resume` would fail: "No conversation
   * found"), a fresh Claude with the same id, so the label still points at it.
   */
  static String claudeResume(String command, java.util.function.Predicate<String> hasConversation) {
    var m = CLAUDE_RESUME.matcher(command);
    return !m.find() || hasConversation.test(m.group(2)) ? command : m.group(1) + " --session-id " + m.group(2);
  }

  /** Whether Claude has a transcript of conversation `id` in any project; when it can't tell, yes. */
  static boolean hasConversation(String id) {
    try (var dirs = Files.list(Path.of(System.getProperty("user.home"), ".claude/projects"))) {
      return dirs.anyMatch(d -> Files.exists(d.resolve(id + ".jsonl")));
    } catch (Exception e) {
      return true;
    }
  }

  /** The conversation Claude Code process `pid` is in: Claude keeps it in ~/.claude/sessions/<pid>.json. */
  static String claudeSession(String pid) {
    try {
      var file = Path.of(System.getProperty("user.home"), ".claude/sessions", pid + ".json");
      var id = str(JsonParser.parseString(Files.readString(file)).getAsJsonObject(), "sessionId");
      return id.matches("[0-9a-f-]{36}") ? id : null; // typed into a shell
    } catch (Exception e) {
      return null;
    }
  }

  /** A kept terminal in the project whose Claude a restart lost: herdr-core put a new shell (`pid`) in its place. */
  record Lost(String address, String pid, String command) {}

  /** A launcher that starts a fresh Claude conversation: it gets an id up front, so a restart can resume exactly that one. */
  static boolean newClaude(String command) {
    return command.matches("claude(\\s.*)?") && !command.matches(".*\\s(-c|-r|--continue|--resume|--session-id)([\\s=].*)?");
  }

  /**
   * A launcher that starts a fresh agy conversation. agy can't take an id up front, so it gets its own log (`--log-file`),
   * which names every conversation it streams; a restart resumes the last one, so it also follows /clear.
   */
  static boolean newAgy(String command) {
    return command.matches("agy(\\s.*)?")
        && !command.matches(".*\\s(-c|-r|-p|-i|--continue|--conversation|--resume|--print|--prompt|--prompt-interactive|--log-file)([\\s=].*)?");
  }

  static final Pattern AGY_LOG = Pattern.compile(" --log-file '([^']*)'$");
  static final Pattern AGY_CONVERSATION = Pattern.compile("Streaming conversation ([0-9a-f-]{36})");

  /**
   * A launcher that starts a fresh codex conversation. codex can't take an id up front either: the poll reads it from the
   * rollout file the running codex holds open ({@link #codexRelabels}) and puts `resume <id>` into the label.
   */
  static boolean newCodex(String command) {
    return command.matches("codex(\\s.*)?") && !command.matches(".*\\s(resume|fork|exec|e|review)(\\s.*)?");
  }

  static final Pattern CODEX_ROLLOUT = Pattern.compile("/rollout-[^/]*-([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})\\.jsonl$");

  /** The conversation codex process `pid` writes, or null: the oldest rollout it holds open (newer ones would be its sub-agents'). */
  // ponytail: Linux /proc only; on macOS codex sessions come back as a plain codex. lsof if that ever matters.
  static String codexSession(String pid) {
    try (var fds = Files.list(Path.of("/proc", pid, "fd"))) {
      return fds.map(f -> {
        try {
          return Files.readSymbolicLink(f).toString();
        } catch (Exception e) {
          return "";
        }
      }).filter(p -> CODEX_ROLLOUT.matcher(p).find()).map(p -> Path.of(p).getFileName().toString()).sorted().findFirst()
          .map(name -> { var m = CODEX_ROLLOUT.matcher("/" + name); m.find(); return m.group(1); }).orElse(null);
    } catch (Exception e) {
      return null;
    }
  }

  record Relabel(String address, String label) {}

  /**
   * Codex launchers in `base`, in the same shell as their label, whose codex writes another conversation than the label
   * resumes: their new labels, the launcher's command plus `resume <id>`. So a /clear or a new codex in that shell is followed.
   */
  static List<Relabel> codexRelabels(String json, String base, Function<String, String> session) {
    var out = new ArrayList<Relabel>();
    for (var e : obj(JsonParser.parseString(json).getAsJsonObject(), "result").getAsJsonArray("terminals")) {
      var o = e.getAsJsonObject();
      var label = str(obj(o, "labels"), RESUME).split(" ", 2);
      var fg = obj(o, "foreground");
      if (label.length != 2 || !label[1].matches("codex(\\s.*)?") || !label[0].equals(str(o, "pid")) || !str(fg, "name").equals("codex")
          || str(fg, "pid").isEmpty() || !Path.of(str(o, "cwd")).startsWith(base)) continue;
      var id = session.apply(str(fg, "pid"));
      if (id != null && !label[1].endsWith(" resume " + id))
        out.add(new Relabel(str(o, "address"), label[0] + " " + label[1].replaceFirst(" resume [0-9a-f-]{36}$", "") + " resume " + id));
    }
    return out;
  }

  /** agy's command plus the last conversation its log streamed; before the first message there is none, and agy starts fresh. */
  static String withConversation(String command, String log) {
    String id = null;
    for (var m = AGY_CONVERSATION.matcher(log); m.find(); ) id = m.group(1);
    return id == null ? command : command + " --conversation " + id;
  }

  /**
   * Terminals in `base` whose shell is not the one their label recorded. A user's /exit leaves the same shell, so only
   * a restart (reboot, core crash) shows up here. A session stopped from the list stays stopped.
   */
  static List<Lost> lost(String json, String base) {
    var out = new ArrayList<Lost>();
    for (var e : obj(JsonParser.parseString(json).getAsJsonObject(), "result").getAsJsonArray("terminals")) {
      var o = e.getAsJsonObject();
      var label = str(obj(o, "labels"), RESUME).split(" ", 2);
      var pid = str(o, "pid");
      if (label.length == 2 && !label[0].isEmpty() && !pid.isEmpty() && !pid.equals(label[0]) && str(obj(o, "labels"), STOPPED).isEmpty()
          && Path.of(str(o, "cwd")).startsWith(base))
        out.add(new Lost(str(o, "address"), pid, label[1]));
    }
    return out;
  }

  // ---------- list rows ----------

  static String group(long ms, long now) {
    var zone = ZoneId.systemDefault();
    var day = LocalDate.ofInstant(Instant.ofEpochMilli(ms), zone);
    var today = LocalDate.ofInstant(Instant.ofEpochMilli(now), zone);
    return !day.isBefore(today) ? "Today" : day.isAfter(today.minusDays(7)) ? "This week" : "Older";
  }

  static String age(long ms, long now) {
    long s = Math.max(0, now - ms) / 1000;
    return s < 60 ? "now" : s < 3600 ? s / 60 + "m" : s < 86400 ? s / 3600 + "h" : s < 604800 ? s / 86400 + "d" : s / 604800 + "w";
  }

  /**
   * Groups by last activity like Air (Today / This week / Older), newest first; sub-agents form a tree
   * under their parent like in Herdr. `collapsed` holds folded group names and folded parents' addresses.
   */
  /** Terminals in the project folder plus all their descendants: sub-agents often work elsewhere (/var/tmp worktrees). */
  /** Online agents with no activity for staleMs; a working one is busy, however old its status. */
  static List<Term> stale(List<Term> terms, long now, long staleMs) {
    return terms.stream().filter(t -> !t.status().isEmpty() && !t.status().equals("working") && now - t.activeMs() >= staleMs).toList();
  }

  static List<Term> inProject(List<Term> terms, String base) {
    var keep = new HashSet<String>();
    for (var t : terms) if (Path.of(t.cwd()).startsWith(base)) keep.add(t.address());
    for (int n = -1; n != keep.size(); ) { // ponytail: O(depth·n), fine for a few hundred terminals
      n = keep.size();
      for (var t : terms) if (keep.contains(t.parent())) keep.add(t.address());
    }
    return terms.stream().filter(t -> keep.contains(t.address())).toList();
  }

  /** Terminals whose title, agent, address or folder contains the query, case ignored; a match whose parent is not one shows at the top. */
  static List<Term> find(List<Term> terms, String query) {
    var q = query.strip().toLowerCase(Locale.ROOT);
    return terms.stream().filter(t -> String.join("\n", t.title(), t.app(), t.address(), t.cwd()).toLowerCase(Locale.ROOT).contains(q)).toList();
  }

  static List<Object> rows(List<Term> terms, Set<String> collapsed, long now) {
    var known = new HashSet<String>();
    for (var t : terms) known.add(t.address());
    var children = new HashMap<String, List<Term>>();
    var tops = new ArrayList<Term>();
    for (var t : terms) {
      if (known.contains(t.parent())) children.computeIfAbsent(t.parent(), k -> new ArrayList<>()).add(t);
      else tops.add(t);
    }
    tops.sort(Comparator.comparingLong(Term::activeMs).reversed());
    var rows = new ArrayList<Object>();
    for (var g : GROUPS) {
      var mine = tops.stream().filter(t -> group(t.activeMs(), now).equals(g)).toList();
      if (mine.isEmpty()) continue;
      rows.add(g);
      if (!collapsed.contains(g)) for (var t : mine) addNested(rows, t, "", "", children, collapsed);
    }
    return rows;
  }

  static void addNested(List<Object> rows, Term t, String guides, String below, Map<String, List<Term>> children, Set<String> collapsed) {
    var kids = children.getOrDefault(t.address(), List.of());
    rows.add(new Row(t, guides, !kids.isEmpty()));
    if (collapsed.contains(t.address())) return;
    for (int i = 0; i < kids.size(); i++) {
      boolean last = i == kids.size() - 1;
      addNested(rows, kids.get(i), below + (last ? "└" : "├"), below + (last ? " " : "│"), children, collapsed);
    }
  }

  /**
   * Which sound a status change deserves: "blocked" when the agent starts waiting for the user, "done" when it stops working.
   * None when the agent is gone (stopped from the list, killed).
   */
  static String sound(String before, String after) {
    if (before == null || before.equals(after) || after.isEmpty()) return null;
    if (after.equals("blocked")) return "blocked";
    return before.equals("working") ? "done" : null;
  }

  /**
   * The agent's own icon (Claude, Codex, Grok…), taken from the Herdr app's icon set when it is installed;
   * otherwise a console for shells and a lightning for agents.
   */
  static Icon programIcon(Term t) {
    for (var name : List.of(t.app(), t.app().replaceFirst("-(code|cli)$", ""), t.program())) {
      var icon = ICONS.computeIfAbsent(name, AirhcToolWindow::loadIcon);
      if (icon.isPresent()) return icon.get();
    }
    return t.status().isEmpty() ? AllIcons.Debugger.Console : AllIcons.Actions.Lightning;
  }

  /** A Herdr icon by name; a console when there is none. */
  static Icon namedIcon(String name) {
    return name == null ? AllIcons.Debugger.Console : ICONS.computeIfAbsent(name, AirhcToolWindow::loadIcon).orElse(AllIcons.Debugger.Console);
  }

  static String[] herdrIcons() {
    try (var files = Files.list(HERDR_ICONS)) {
      return files.map(f -> f.getFileName().toString()).filter(n -> n.endsWith(".svg")).map(n -> n.substring(0, n.length() - 4)).sorted().toArray(String[]::new);
    } catch (Exception e) {
      return new String[0];
    }
  }

  /** Session editor tabs show the agent's icon, as the list does; registered `order="first"` over the terminal's own. */
  public static final class TabIcons implements FileIconProvider {
    @Override
    public Icon getIcon(VirtualFile file, int flags, Project project) {
      return file.getUserData(TAB_ICON);
    }
  }

  static Optional<Icon> loadIcon(String name) {
    // The name is reported by the program in the terminal: never let it leave the icons folder.
    if (!name.matches("[A-Za-z0-9_-]+") || !Files.isRegularFile(HERDR_ICONS.resolve(name + ".svg"))) return Optional.empty();
    try {
      // ponytail: the text color is baked in at first load; a theme switch needs an IDE restart to recolor one-color icons.
      var fg = "#" + ColorUtil.toHex(UIUtil.getLabelForeground());
      var copy = Path.of(PathManager.getTempPath(), "airhc-icons", name + ".svg");
      Files.createDirectories(copy.getParent());
      Files.writeString(copy, normalizeSvg(Files.readString(HERDR_ICONS.resolve(name + ".svg")), fg));
      return Optional.ofNullable(IconLoader.findIcon(copy.toUri().toURL()));
    } catch (Exception e) {
      return Optional.empty();
    }
  }

  /** Makes a web-style SVG (1em size, currentColor, or no color at all) a 16px icon drawn in `fg`; colored icons keep their colors. */
  static String normalizeSvg(String svg, String fg) {
    int a = svg.indexOf("<svg"), b = svg.indexOf('>', a);
    var root = svg.substring(a, b).replaceAll("\\s(width|height|style)=\"[^\"]*\"", "");
    boolean colored = Pattern.compile("#[0-9a-fA-F]{3,8}|rgb\\(|url\\(").matcher(svg).find();
    if (!colored && !root.contains("fill=")) root += " fill=\"" + fg + "\"";
    return (svg.substring(0, a) + root + " width=\"16\" height=\"16\"" + svg.substring(b)).replace("currentColor", fg);
  }

  static Icon statusIcon(String status) {
    return switch (status) {
      case "working" -> AnimatedIcon.Default.INSTANCE;
      case "blocked" -> AllIcons.General.Warning;
      case "done" -> AllIcons.RunConfigurations.TestPassed;
      case "idle" -> AllIcons.RunConfigurations.TestNotRan;
      default -> EmptyIcon.ICON_16;
    };
  }

  /** Paints a row's tree connectors; blank indent for top-level rows and headers. */
  static final class Guides extends JComponent {
    String guides = "";
    int pad = 22;

    @Override
    public Dimension getPreferredSize() {
      return new Dimension(JBUI.scale(pad + 16 * guides.length()), 0);
    }

    @Override
    protected void paintComponent(Graphics g) {
      g.setColor(JBColor.border());
      int h = getHeight();
      for (int i = 0; i < guides.length(); i++) {
        int x = JBUI.scale(pad + 16 * i + 8);
        char c = guides.charAt(i);
        if (c == '│' || c == '├') g.drawLine(x, 0, x, h);
        if (c == '└') g.drawLine(x, 0, x, h / 2);
        if (c == '├' || c == '└') g.drawLine(x, h / 2, x + JBUI.scale(10), h / 2);
      }
    }
  }

  // ---------- UI ----------

  @Override
  public void createToolWindowContent(Project project, ToolWindow toolWindow) {
    var panel = new Sessions(project, toolWindow);
    toolWindow.getContentManager().addContent(toolWindow.getContentManager().getFactory().createContent(panel, "", false));
    // pale version next to "AirHerdr" in the header (a content name would look like a tab button)
    var plugin = com.intellij.ide.plugins.PluginManager.getPluginByClass(AirhcToolWindow.class);
    if (plugin != null && toolWindow instanceof com.intellij.openapi.wm.ex.ToolWindowEx ex) ex.setTabActions(new Version("v" + plugin.getVersion()));
  }

  static final class Version extends DumbAwareAction implements com.intellij.openapi.actionSystem.ex.CustomComponentAction {
    final String text;
    Version(String text) { this.text = text; }
    @Override public void actionPerformed(AnActionEvent e) {}
    @Override public JComponent createCustomComponent(com.intellij.openapi.actionSystem.Presentation p, String place) {
      var label = new javax.swing.JLabel(text);
      label.setForeground(UIUtil.getContextHelpForeground());
      return label;
    }
  }

  /** Ctrl+Shift+T (plugin.xml): New Session from anywhere in the IDE, including a session tab's terminal. */
  public static final class NewSession extends DumbAwareAction implements TerminalAllowedActionsProvider {
    @Override
    public void actionPerformed(AnActionEvent e) {
      var window = e.getProject() == null ? null : ToolWindowManager.getInstance(e.getProject()).getToolWindow("AirHerdr");
      // getContentManager() builds the panel if the tool window was never opened
      var content = window == null ? null : window.getContentManager().getContent(0);
      if (content != null && content.getComponent() instanceof Sessions s) s.newSession();
    }

    @Override
    public void update(AnActionEvent e) {
      e.getPresentation().setEnabled(e.getProject() != null);
    }

    @Override
    public ActionUpdateThread getActionUpdateThread() {
      return ActionUpdateThread.BGT;
    }

    /** Without this the terminal of a session tab takes the shortcut for the shell. */
    @Override
    public List<String> getActionIds() {
      return List.of("airhc.NewSession");
    }
  }

  static final class Sessions extends JPanel {
    final Project project;
    final PropertiesComponent props;
    final DefaultListModel<Object> model = new DefaultListModel<>();
    final JBList<Object> list = new JBList<>(model) {
      // Rows as wide as the panel, never wider: a narrow panel cuts the title, time and status stay at the right edge.
      @Override
      public boolean getScrollableTracksViewportWidth() {
        return true;
      }

      // None over the stop/resume button: the IDE pins a list tooltip to the row, right under the pointer, and its text
      // pane (I-beam) took the pointer from the list, so the cursor blinked between hand and I-beam.
      @Override
      public String getToolTipText(MouseEvent e) {
        return button(e.getPoint()) >= 0 ? null : super.getToolTipText(e);
      }
    };
    final Set<String> collapsed = new HashSet<>();
    final Map<String, TerminalViewVirtualFile> tabs = new HashMap<>();
    final JPanel buttons = new JPanel(new WrapLayout(FlowLayout.LEFT, 4, 4));
    final JButton newSession = new JButton("terminal",namedIcon("shell"));
    final SearchTextField search = new SearchTextField(false);
    volatile List<Term> terms = List.of();
    Map<String, String> statuses; // address → status at the previous read, null before the first
    int hovered = -1; // row whose stop/resume button is under the pointer
    final Map<String, Long> pressed = new HashMap<>(); // address → when its button was pressed; EDT only
    long swept; // when stale agents were last stopped; 0: on the first poll

    Sessions(Project project, ToolWindow toolWindow) {
      super(new BorderLayout());
      this.project = project;
      this.props = PropertiesComponent.getInstance(project);
      var saved = props.getList(COLLAPSED);
      if (saved != null) collapsed.addAll(saved);

      newSession.addActionListener(e -> newSession());
      var toolbar = ActionManager.getInstance().createActionToolbar("hc", new DefaultActionGroup(
          DumbAwareAction.create("Add Launcher…", AllIcons.General.Add, e -> editLauncher(null)),
          toggle("All Projects", "Show sessions outside this project", AllIcons.General.Filter, () -> props.getBoolean(ALL), on -> {
            props.setValue(ALL, on);
            render();
          }),
          toggle("Sounds", "Play a sound when an agent stops or waits for you", AllIcons.Toolwindows.Notifications,
              () -> !PropertiesComponent.getInstance().getBoolean(MUTE), on -> PropertiesComponent.getInstance().setValue(MUTE, !on)),
          DumbAwareAction.create("Settings…", AllIcons.General.Settings, e -> editSettings())), true);
      toolbar.setTargetComponent(list);
      var top = new JPanel(new BorderLayout());
      top.setBorder(JBUI.Borders.empty(2, 4));
      var term = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 4));
      term.add(newSession);
      top.add(term, BorderLayout.WEST);
      top.add(toolbar.getComponent(), BorderLayout.EAST);
      top.add(buttons, BorderLayout.SOUTH);
      renderLaunchers();
      search.addDocumentListener(new DocumentAdapter() {
        @Override
        protected void textChanged(javax.swing.event.DocumentEvent e) {
          render();
        }
      });
      var north = new JPanel(new BorderLayout());
      north.add(top, BorderLayout.NORTH);
      // Same left edge as the terminal and launcher buttons above it: 4 px border + 4 px gap.
      var box = new JPanel(new BorderLayout());
      box.setBorder(JBUI.Borders.empty(0, 8, 4, 8));
      box.add(search);
      north.add(box, BorderLayout.SOUTH);
      add(north, BorderLayout.NORTH);
      add(ScrollPaneFactory.createScrollPane(list, true), BorderLayout.CENTER);

      list.getEmptyText().setText("No hc sessions");
      list.setFixedCellHeight(JBUI.scale(28));
      // Without this JBList repaints a hovered row with a long title at its full width, as an overlay running past
      // the panel: the chevron, time and status slide away from the right edge and clicks miss the chevron.
      list.setExpandableItemsEnabled(false);
      ClientProperty.put(list, AnimatedIcon.ANIMATION_IN_RENDERER_ALLOWED, true);
      var row = new JPanel(new BorderLayout());
      var guide = new Guides();
      var left = new SimpleColoredComponent();
      var fold = new JBLabel();
      var time = new JBLabel();
      var status = new JBLabel();
      var right = Box.createHorizontalBox();
      left.setOpaque(false);
      left.setIpad(JBUI.emptyInsets());
      time.setBorder(JBUI.Borders.empty(0, 6));
      right.setBorder(JBUI.Borders.emptyRight(10));
      right.add(fold);
      right.add(time);
      right.add(status);
      row.add(guide, BorderLayout.WEST);
      row.add(left, BorderLayout.CENTER);
      row.add(right, BorderLayout.EAST);
      list.setCellRenderer((l, value, index, selected, focused) -> {
        left.clear();
        if (value instanceof Row(Term t, String guides, boolean parent)) {
          var fg = UIUtil.getListForeground(selected, focused);
          // offline: the agent is gone, its row stays grey with a resume button
          var offline = !t.resume().isEmpty();
          guide.guides = guides;
          guide.pad = 22;
          left.setIcon(offline ? IconLoader.getDisabledIcon(programIcon(t)) : programIcon(t));
          left.append(t.title(), new SimpleTextAttributes("blocked".equals(t.status()) ? SimpleTextAttributes.STYLE_BOLD : SimpleTextAttributes.STYLE_PLAIN,
              offline && !selected ? UIUtil.getInactiveTextColor() : fg));
          fold.setIcon(!parent ? null : folds().contains(t.address()) ? AllIcons.General.ArrowRight : AllIcons.General.ArrowDown);
          time.setText(guides.isEmpty() ? age(t.activeMs(), System.currentTimeMillis()) : "");
          time.setForeground(selected ? fg : UIUtil.getContextHelpForeground());
          // The status is the button: hovered, an online agent's turns into stop; an offline one is always resume.
          status.setIcon(System.currentTimeMillis() - pressed.getOrDefault(t.address(), 0L) < 3000 ? AnimatedIcon.Default.INSTANCE
              : offline ? AllIcons.Actions.Execute : index == hovered ? AllIcons.Actions.Suspend : statusIcon(t.status()));
          row.setBackground(UIUtil.getListBackground(selected, focused));
          row.setToolTipText(t.title() + " · " + t.app() + (t.status().isEmpty() ? "" : " · " + t.status()) + " · " + t.address() + " · " + t.cwd()
              + (offline ? " · resume: " + t.resume() : ""));
        } else {
          guide.guides = "";
          guide.pad = 6;
          left.setIcon(folds().contains(value) ? AllIcons.General.ArrowRight : AllIcons.General.ArrowDown);
          left.append(String.valueOf(value), SimpleTextAttributes.REGULAR_ATTRIBUTES);
          fold.setIcon(null);
          time.setText("");
          status.setIcon(null);
          row.setBackground(UIUtil.getListBackground());
          row.setToolTipText(null);
        }
        return row;
      });

      var mouse = new MouseAdapter() {
        @Override
        public void mousePressed(MouseEvent e) {
          int i = list.locationToIndex(e.getPoint());
          if (i >= 0 && list.getCellBounds(i, i).contains(e.getPoint()) && SwingUtilities.isRightMouseButton(e)) list.setSelectedIndex(i);
        }

        @Override
        public void mouseMoved(MouseEvent e) {
          hover(button(e.getPoint()));
        }

        @Override
        public void mouseExited(MouseEvent e) {
          hover(-1);
        }
      };
      list.addMouseListener(mouse);
      list.addMouseMotionListener(mouse);
      // Like Air: one click opens the session. A click on a group header, or on a parent's right side (chevron), folds it.
      // ClickListener, not mouseClicked: AWT drops the click when the pointer moves a pixel between press and release
      // (touchpad, quick click), so the row got selected but no tab opened. ClickListener allows a few pixels.
      new ClickListener() {
        @Override
        public boolean onClick(MouseEvent e, int clickCount) {
          int i = list.locationToIndex(e.getPoint());
          if (i < 0 || !list.getCellBounds(i, i).contains(e.getPoint()) || !SwingUtilities.isLeftMouseButton(e)) return false;
          if (model.get(i) instanceof String g) {
            fold(g);
            return true;
          }
          var r = (Row) model.get(i);
          if (button(e.getPoint()) == i) {
            press(r.term());
            return true;
          }
          list.getCellRenderer().getListCellRendererComponent(list, r, i, false, false);
          right.invalidate(); // measure this row, not whichever was painted last
          var cell = list.getCellBounds(i, i);
          if (r.parent() && e.getX() >= cell.x + cell.width - right.getPreferredSize().width) {
            fold(r.term().address());
          } else open(r.term());
          return true;
        }
      }.installOn(list);
      list.registerKeyboardAction(e -> {
        if (selected() != null) open(selected());
      }, KeyStroke.getKeyStroke("ENTER"), JList.WHEN_FOCUSED);
      PopupHandler.installPopupMenu(list, new DefaultActionGroup(
          DumbAwareAction.create("Send Message…", e -> {
            var t = selected();
            if (t == null) return;
            var text = Messages.showMultilineInputDialog(project, "Message to " + t.title(), "Send Message", "", null, null);
            if (text != null && !text.isBlank()) bg(() -> hc(null, List.of("send", t.address(), text)));
          }),
          DumbAwareAction.create("Interrupt", e -> {
            var t = selected();
            if (t != null) bg(() -> hc(null, List.of("interrupt", t.address())));
          }),
          DumbAwareAction.create("Kill", e -> {
            var t = selected();
            if (t == null || Messages.showYesNoDialog(project, "Kill " + t.title() + " (" + t.address() + ")?", "Kill", null) != Messages.YES) return;
            bg(() -> {
              hc(null, List.of("kill", t.address()));
              refresh();
            });
          })), "hcSessions");

      // ponytail: 2s poll (one `hc connect` call, ~10ms); switch to `hc events` if statuses must be instant.
      var alarm = new Alarm(Alarm.ThreadToUse.POOLED_THREAD, toolWindow.getDisposable());
      alarm.addRequest(new Runnable() {
        @Override
        public void run() {
          refresh(); // also while hidden: sounds must not depend on the panel being shown
          alarm.addRequest(this, 2000);
        }
      }, 0);
    }

    /** Folds or unfolds a group or parent and remembers it per project; gone terminals are dropped, groups kept. */
    void fold(String key) {
      if (folds() != collapsed) return; // searching shows everything unfolded; a click must not change the saved folds
      if (!collapsed.remove(key)) collapsed.add(key);
      var live = new HashSet<String>();
      for (var t : terms) live.add(t.address());
      if (!live.isEmpty()) collapsed.removeIf(k -> !live.contains(k) && !GROUPS.contains(k));
      props.setList(COLLAPSED, collapsed);
      render();
    }

    Term selected() {
      return list.getSelectedValue() instanceof Row r ? r.term() : null;
    }

    /** The row whose status button is at `p` (the icon at the right edge of an online or resumable session), or -1. */
    int button(java.awt.Point p) {
      int i = list.locationToIndex(p);
      if (i < 0) return -1;
      var cell = list.getCellBounds(i, i);
      return cell.contains(p) && p.x >= cell.x + cell.width - JBUI.scale(30) && model.get(i) instanceof Row r
          && (!r.term().status().isEmpty() || !r.term().resume().isEmpty()) ? i : -1;
    }

    void hover(int i) {
      if (i == hovered) return;
      hovered = i;
      // No hand cursor, and no tooltip left over the button: on Wayland (WLToolkit) the pointer blinked between the hand
      // and a tooltip's I-beam. The button shows itself by its icon: stop, or resume.
      if (i >= 0) IdeTooltipManager.getInstance().hideCurrentNow(false);
      list.repaint();
    }

    /** The status button: stops an online agent, resumes an offline one. A second press within 3 s is ignored. */
    void press(Term t) {
      long now = System.currentTimeMillis();
      if (now - pressed.getOrDefault(t.address(), 0L) < 3000) return;
      pressed.put(t.address(), now);
      list.repaint();
      if (t.resume().isEmpty()) stop(t, true);
      else wake(t);
    }

    /**
     * Stops the agent but keeps its row. The terminal is kept (an agent with no shell under it gets one from herdr-core),
     * labels remember the title and the command that resumes the conversation, then the agent gets SIGTERM. An agent that
     * can't be resumed is stopped only if the user agrees (`ask`); without `ask` it is left running.
     */
    void stop(Term t, boolean ask) {
      bg(() -> {
        var o = JsonParser.parseString(hc(null, List.of("get", t.address(), "--json"))).getAsJsonObject();
        var fg = obj(o, "foreground");
        var pid = str(fg, "pid");
        if (pid.isEmpty() || str(obj(o, "status"), "state").isEmpty()) return; // the agent is gone already: never SIGTERM the shell
        var name = str(fg, "name");
        var label = str(obj(o, "labels"), RESUME).split(" ", 2);
        var id = name.equals("claude") ? claudeSession(pid) : name.equals("codex") ? codexSession(pid) : null;
        var command = resumeCommand(name, label.length == 2 ? label[1] : "", id);
        Job kill = () -> {
          hc(null, List.of("keep", t.address()));
          var labels = new ArrayList<>(List.of("label", t.address(), STOPPED + "=" + t.activeMs() + " " + t.title()));
          if (command != null) labels.add(RESUME + "=" + str(o, "pid") + " " + command);
          hc(null, labels);
          ProcessHandle.of(Long.parseLong(pid)).ifPresent(ProcessHandle::destroy);
          refresh();
        };
        if (command != null) kill.run();
        else if (ask) ApplicationManager.getApplication().invokeLater(() -> {
          if (Messages.showYesNoDialog(project, t.title() + " (" + name + ") can't be resumed after a stop. Stop it?", "Stop", null) == Messages.YES) bg(kill);
        });
      });
    }

    /** Brings a stopped agent back in its shell: the stop mark goes, then the same path as after a restart. */
    void wake(Term t) {
      bg(() -> {
        var pid = str(JsonParser.parseString(hc(null, List.of("get", t.address(), "--json"))).getAsJsonObject(), "pid");
        hc(null, List.of("label", t.address(), STOPPED + "="));
        resume(new Lost(t.address(), pid, t.resume()));
        refresh();
      });
    }

    /** Background thread: reads terminals from hc. */
    void refresh() {
      try {
        var json = hc(LIST_REQUEST, List.of("connect"));
        terms = parse(json);
        if (project.getBasePath() != null) for (var l : lost(json, project.getBasePath())) {
          try {
            resume(l);
          } catch (Exception e) { // the list must not go empty over one terminal; a label that didn't move is retried next poll
          }
        }
        if (project.getBasePath() != null) for (var r : codexRelabels(json, project.getBasePath(), AirhcToolWindow::codexSession)) {
          try {
            hc(null, List.of("label", r.address(), RESUME + "=" + r.label()));
          } catch (Exception e) { // retried next poll
          }
        }
        // Hourly, and on the first poll (an IDE opened in the morning): agents idle for the set hours (12) are stopped like with the button.
        long now = System.currentTimeMillis();
        var app = PropertiesComponent.getInstance();
        if (project.getBasePath() != null && app.getBoolean(AUTOSTOP, true) && sweepDue(now))
          for (var t : stale(inProject(terms, project.getBasePath()), now, app.getInt(IDLE_HOURS, DEFAULT_IDLE_HOURS) * HOUR_MS)) stop(t, false);
      } catch (Exception e) {
        terms = List.of();
        ApplicationManager.getApplication().invokeLater(() -> list.getEmptyText().setText("hc: " + e.getMessage()));
      }
      notifyChanges(mine());
      render();
    }

    /** Whether the hourly stop of stale agents is due; true once per hour, so polls racing (a stop refreshes too) don't run it twice. */
    synchronized boolean sweepDue(long now) {
      if (now - swept < SWEEP_MS) return false;
      swept = now;
      return true;
    }

    List<Term> mine() {
      var base = project.getBasePath();
      return props.getBoolean(ALL) || base == null ? terms : inProject(terms, base);
    }

    /** Plays at most one sound per kind for the status changes since the previous read; the first read only records. */
    synchronized void notifyChanges(List<Term> now) {
      var kinds = new HashSet<String>();
      if (statuses != null) for (var t : now) {
        var kind = sound(statuses.get(t.address()), t.status());
        if (kind != null) kinds.add(kind);
      }
      statuses = new HashMap<>();
      for (var t : now) statuses.put(t.address(), t.status());
      if (PropertiesComponent.getInstance().getBoolean(MUTE)) return;
      for (var kind : kinds) {
        try {
          var file = SOUND_FILES.get(kind).stream().filter(f -> Files.exists(Path.of(f))).findFirst();
          // paplay: 65536 is full volume
          if (file.isPresent()) new ProcessBuilder("paplay", "--volume=" + 65536 * PropertiesComponent.getInstance().getInt(VOLUME, DEFAULT_VOLUME) / 100, file.get()).start();
        } catch (Exception ignored) { // no player: stay silent
        }
      }
    }

    /** EDT: the folds in effect; none while searching, so a match inside a folded group or parent is seen. */
    Set<String> folds() {
      return search.getText().isBlank() ? collapsed : Set.of();
    }

    /** Any thread: applies filter, search and folding to the last read terminals. */
    void render() {
      var mine = mine();
      var all = terms;
      ApplicationManager.getApplication().invokeLater(() -> {
        // Editor tabs carry the same title as the list, and follow it when the agent renames its session.
        tabs.values().removeIf(f -> !FileEditorManager.getInstance(project).isFileOpen(f));
        for (var t : all) if (tabs.containsKey(t.address())) retitle(tabs.get(t.address()), t);
        var query = search.getText();
        var rows = rows(query.isBlank() ? mine : find(mine, query), folds(), System.currentTimeMillis());
        if (rows.equals(Collections.list(model.elements()))) {
          list.repaint(); // ages tick
          return;
        }
        var was = selected();
        model.clear();
        model.addAll(rows);
        if (was != null) for (int i = 0; i < rows.size(); i++) {
          if (rows.get(i) instanceof Row r && r.term().address().equals(was.address())) list.setSelectedIndex(i);
        }
      });
    }

    /** Opens the session as an editor tab running `hc attach`; an already open one is focused. */
    void open(Term t) {
      var editors = FileEditorManager.getInstance(project);
      var file = tabs.get(t.address());
      if (file == null || !editors.isFileOpen(file)) {
        // Like the IDE's Move to Editor: create in the terminal tool window, then detach. shouldAddToToolWindow(false)
        // would skip that step but is Internal API, which Marketplace rejects.
        var tabsManager = TerminalToolWindowTabsManager.getInstance(project);
        var tab = tabsManager.createTabBuilder()
            .shellCommand(List.of(hcPath(), "attach", t.address()))
            .workingDirectory(t.cwd())
            .tabName(t.title())
            .requestFocus(false)
            .restoreOnProjectReopen(false)
            .createTab();
        tabsManager.detachTab(tab);
        file = new TerminalViewVirtualFile(tab);
        retitle(file, t);
        tabs.put(t.address(), file);
      }
      editors.openFile(file, true);
    }

    /**
     * The tab follows its list row. Title: a user-defined one wins over the program's own, and the terminal editor renames
     * its tab after it. Icon: read by {@link TabIcons}, the tab is redrawn only when it changes (shell → agent).
     */
    void retitle(TerminalViewVirtualFile file, Term t) {
      file.getTab().getView().getTitle().change(state -> {
        state.setUserDefinedTitle(t.title());
        return kotlin.Unit.INSTANCE;
      });
      var icon = programIcon(t);
      if (file.getUserData(TAB_ICON) != icon) {
        file.putUserData(TAB_ICON, icon);
        FileEditorManagerEx.getInstanceEx(project).updateFilePresentation(file);
      }
    }

    void newSession() {
      newSession(null);
    }

    /**
     * A new hc shell in the project folder, opened as an editor tab. A launcher's `command` is typed into it, so the
     * shell's aliases and functions work and the shell stays when the agent exits; without one the agent is started by hand.
     */
    void newSession(String command) {
      bg(() -> {
        // --keep: after a restart herdr-core puts a shell back in its place (same address and labels) instead of dropping it.
        var o = JsonParser.parseString(hc(null, List.of("run", "--bg", "--json", "--no-parent", "--keep", "--cwd", String.valueOf(project.getBasePath())))).getAsJsonObject();
        var typed = command;
        String resume = null;
        if (command != null && newClaude(command)) {
          var id = UUID.randomUUID();
          typed = command + " --session-id " + id;
          resume = command + " --resume " + id;
        } else if (command != null && newAgy(command)) {
          // ponytail: logs are never deleted (tens of KB each); clean the folder by hand if it ever matters.
          var log = Path.of(PathManager.getSystemPath(), "airhc", "agy-" + UUID.randomUUID() + ".log");
          Files.createDirectories(log.getParent());
          typed = resume = command + " --log-file '" + log + "'";
        } else if (command != null && newCodex(command)) {
          resume = command; // `resume <id>` is added by the poll once codex has a conversation
        }
        if (resume != null) {
          // `run --bg` answers before the shell exists (pid null); `get` has it.
          var pid = str(JsonParser.parseString(hc(null, List.of("get", str(o, "address"), "--json"))).getAsJsonObject(), "pid");
          if (!pid.isEmpty()) hc(null, List.of("label", str(o, "address"), RESUME + "=" + pid + " " + resume));
        }
        if (typed != null) hc(null, List.of("send", str(o, "address"), typed));
        var t = new Term(str(o, "address"), str(o, "agent"), str(o, "agent"), str(o, "agent"), str(o, "cwd"), "", System.currentTimeMillis(), "", "");
        ApplicationManager.getApplication().invokeLater(() -> open(t));
        refresh();
      });
    }

    /**
     * Resumes a Claude conversation a restart cut off, in the shell herdr-core put in its place. The label moves to that
     * shell first, so the next poll (or another IDE window) doesn't type it again.
     */
    // ponytail: a window per project; two open projects nested in one another could both resume the same terminal.
    void resume(Lost l) throws Exception {
      hc(null, List.of("label", l.address(), RESUME + "=" + l.pid() + " " + l.command()));
      var typed = claudeResume(l.command(), AirhcToolWindow::hasConversation);
      var log = AGY_LOG.matcher(typed);
      if (log.find()) { // agy rewrites its log on start, so the label keeps the plain command and the id is read anew each time
        var file = Path.of(log.group(1));
        typed = withConversation(typed, Files.exists(file) ? new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1) : "");
      }
      hc(null, List.of("send", l.address(), typed));
    }

    // ponytail: launchers are app-wide, but another open project window shows a new one only after an IDE restart.
    static List<Launcher> launchers() {
      var saved = PropertiesComponent.getInstance().getList(LAUNCHERS);
      return saved == null ? List.of() : saved.stream().map(Launcher::load).toList();
    }

    void saveLaunchers(List<Launcher> all) {
      PropertiesComponent.getInstance().setList(LAUNCHERS, all.stream().map(Launcher::save).toList());
      renderLaunchers();
    }

    /** A button per launcher, on the row under terminal; right-click edits or removes one. */
    void renderLaunchers() {
      buttons.removeAll();
      for (var l : launchers()) {
        var b = new JButton(l.name(), namedIcon(l.icon()));
        b.setToolTipText(l.command());
        b.addActionListener(e -> newSession(l.command()));
        PopupHandler.installPopupMenu(b, new DefaultActionGroup(DumbAwareAction.create("Edit " + l.name() + "…", e -> editLauncher(l)), DumbAwareAction.create("Remove " + l.name(), e -> {
          var all = new ArrayList<>(launchers());
          all.remove(l);
          saveLaunchers(all);
        })), "airhcLauncher");
        buttons.add(b);
      }
      buttons.setVisible(buttons.getComponentCount() > 0);
      buttons.revalidate();
      buttons.repaint();
    }

    /** Name, command (`claude --model fable`) and icon of a launcher button: a new one from the + button (old == null), or old edited in place. */
    void editLauncher(Launcher old) {
      var name = new JBTextField(old == null ? "" : old.name());
      var command = new JBTextField(old == null ? "" : old.command());
      var icon = new ComboBox<>(herdrIcons());
      if (old != null) icon.setSelectedItem(old.icon());
      icon.setRenderer(new SimpleListCellRenderer<String>() {
        @Override
        public void customize(JList<? extends String> list, String value, int index, boolean selected, boolean focused) {
          setText(value);
          setIcon(namedIcon(value));
        }
      });
      // Typed into the session's shell, so any flags work; selectable, to copy one into Command.
      var hint = new JBLabel("<html>claude --model fable --effort high<br>"
          + "codex -m gpt-6.2-sol -c model_reasoning_effort=high<br>"
          + "agy --model gemini-4-neon --effort high (model without its -high suffix: <code>agy models</code>)</html>",
          UIUtil.ComponentStyle.SMALL, UIUtil.FontColor.BRIGHTER);
      hint.setCopyable(true);
      var form = FormBuilder.createFormBuilder()
          .addLabeledComponent("Name:", name)
          .addLabeledComponent("Command:", command)
          .addComponentToRightColumn(hint)
          .addLabeledComponent("Icon:", icon)
          .getPanel();
      var dialog = new DialogWrapper(project) {
        {
          setTitle(old == null ? "New Launcher" : "Edit Launcher");
          setOKButtonText(old == null ? "Add" : "Save");
          init();
        }

        @Override
        protected JComponent createCenterPanel() {
          return form;
        }

        @Override
        public JComponent getPreferredFocusedComponent() {
          return name;
        }

        @Override
        protected ValidationInfo doValidate() {
          return name.getText().isBlank() ? new ValidationInfo("Enter a name", name)
              : command.getText().isBlank() ? new ValidationInfo("Enter a command", command) : null;
        }
      };
      if (!dialog.showAndGet()) return;
      var all = new ArrayList<>(launchers());
      var l = new Launcher(name.getText().strip(), String.valueOf(icon.getSelectedItem()), command.getText().strip());
      int i = all.indexOf(old);
      if (i >= 0) all.set(i, l);
      else all.add(l); // new, or old already removed elsewhere
      saveLaunchers(all);
    }

    /** The gear: every setting in one dialog. All Projects is this project's; the rest are for all projects. */
    void editSettings() {
      var app = PropertiesComponent.getInstance();
      var all = new JBCheckBox("Show sessions from all projects", props.getBoolean(ALL));
      var sounds = new JBCheckBox("Play a sound when an agent finishes or waits for you", !app.getBoolean(MUTE));
      var volume = new JBIntSpinner(app.getInt(VOLUME, DEFAULT_VOLUME), 0, 100);
      var autostop = new JBCheckBox("Stop idle agents automatically", app.getBoolean(AUTOSTOP, true));
      var hours = new JBIntSpinner(app.getInt(IDLE_HOURS, DEFAULT_IDLE_HOURS), 1, 720);
      Runnable enable = () -> {
        volume.setEnabled(sounds.isSelected());
        hours.setEnabled(autostop.isSelected());
      };
      enable.run();
      sounds.addItemListener(e -> enable.run());
      autostop.addItemListener(e -> enable.run());
      var hint = new JBLabel("Checked every hour. Working agents are left alone; a stopped one resumes from its row.",
          UIUtil.ComponentStyle.SMALL, UIUtil.FontColor.BRIGHTER);
      var form = FormBuilder.createFormBuilder()
          .addComponent(all)
          .addSeparator()
          .addComponent(sounds)
          .addLabeledComponent("Volume, %:", volume)
          .addSeparator()
          .addComponent(autostop)
          .addLabeledComponent("Stop after idle, hours:", hours)
          .addComponentToRightColumn(hint)
          .getPanel();
      var dialog = new DialogWrapper(project) {
        {
          setTitle("AirHerdr Settings");
          init();
        }

        @Override
        protected JComponent createCenterPanel() {
          return form;
        }
      };
      if (!dialog.showAndGet()) return;
      props.setValue(ALL, all.isSelected());
      app.setValue(MUTE, !sounds.isSelected());
      app.setValue(VOLUME, volume.getNumber(), DEFAULT_VOLUME);
      app.setValue(AUTOSTOP, autostop.isSelected(), true); // with its default: the 2-argument form drops false, read back as true
      app.setValue(IDLE_HOURS, hours.getNumber(), DEFAULT_IDLE_HOURS);
      synchronized (this) {
        swept = 0; // a new idle time applies at the next poll, not within the hour
      }
      render();
    }

    static DumbAwareToggleAction toggle(String text, String description, Icon icon, java.util.function.BooleanSupplier get, java.util.function.Consumer<Boolean> set) {
      return new DumbAwareToggleAction(text, description, icon) {
        @Override
        public boolean isSelected(AnActionEvent e) {
          return get.getAsBoolean();
        }

        @Override
        public void setSelected(AnActionEvent e, boolean state) {
          set.accept(state);
        }

        @Override
        public ActionUpdateThread getActionUpdateThread() {
          return ActionUpdateThread.BGT;
        }
      };
    }

    interface Job {
      void run() throws Exception;
    }

    void bg(Job job) {
      ApplicationManager.getApplication().executeOnPooledThread(() -> {
        try {
          job.run();
        } catch (Exception e) {
          ApplicationManager.getApplication().invokeLater(() -> Messages.showErrorDialog(project, String.valueOf(e.getMessage()), "hc"));
        }
      });
    }
  }

  /** Self-check, run by build.sh: parsing, grouping, nesting, folding, ages. */
  public static void main(String[] a) {
    long now = System.currentTimeMillis(), day = 86_400_000L;
    var terms = parse("{\"result\":{\"terminals\":["
        + "{\"address\":\"t1\",\"cwd\":\"/x\",\"foreground\":{\"name\":\"bash\"},\"name\":null,\"title\":\"\",\"status\":null,\"status_ms\":" + (now - 30 * day) + ",\"parent\":null},"
        + "{\"address\":\"t2\",\"cwd\":\"/x\",\"title\":\"Fix login\",\"status\":{\"app\":\"claude-code\",\"state\":\"blocked\"},\"status_ms\":" + now + ",\"parent\":null},"
        + "{\"address\":\"t3\",\"cwd\":\"/x\",\"title\":\"helper\",\"status\":null,\"status_ms\":" + (now - 30 * day) + ",\"parent\":\"t2\"},"
        + "{\"address\":\"t4\",\"cwd\":\"/x\",\"title\":\"sub\",\"status\":null,\"status_ms\":" + now + ",\"parent\":\"t3\"},"
        + "{\"address\":\"t5\",\"cwd\":\"/x\",\"title\":\"helper2\",\"status\":null,\"status_ms\":" + now + ",\"parent\":\"t2\"}]}}");
    var t1 = terms.get(0);
    var t2 = terms.get(1);
    var t3 = terms.get(2);
    check(t1.title().equals("bash") && t1.status().isEmpty() && t2.app().equals("claude-code") && t2.status().equals("blocked"), terms);
    var t4 = terms.get(3);
    var t5 = terms.get(4);
    var rows = rows(terms, Set.of(), now);
    check(rows.equals(List.of("Today", new Row(t2, "", true), new Row(t3, "├", true), new Row(t4, "│└", false),
        new Row(t5, "└", false), "Older", new Row(t1, "", false))), rows);
    var away = parse("{\"result\":{\"terminals\":["
        + "{\"address\":\"t6\",\"cwd\":\"/var/tmp/w\",\"parent\":\"t4\"},{\"address\":\"t7\",\"cwd\":\"/y\",\"parent\":null}]}}");
    var all = new ArrayList<>(terms);
    all.addAll(away);
    check(inProject(all, "/x").equals(new ArrayList<>(List.of(t1, t2, t3, t4, t5, away.get(0)))), "project keeps sub-agents outside it");
    check(find(terms, " FIX ").equals(List.of(t2)) && find(terms, "claude").equals(List.of(t2)) && find(terms, "t4").equals(List.of(t4))
        && find(terms, "/x").size() == 5 && find(terms, "nope").isEmpty(), "find");
    check(rows(find(terms, "sub"), Set.of(), now).equals(List.of("Today", new Row(t4, "", false))), "found sub-agent shows at the top");
    check(rows(terms, Set.of("Today"), now).equals(List.of("Today", "Older", new Row(t1, "", false))), "fold group");
    check(rows(terms, Set.of("t2"), now).subList(0, 2).equals(List.of("Today", new Row(t2, "", true))), "fold parent");
    check(age(now - 5 * 60_000, now).equals("5m") && age(now - 3 * day, now).equals("3d") && age(now - 15 * day, now).equals("2w"), "age");
    check("blocked".equals(sound("working", "blocked")) && "done".equals(sound("working", "idle")) && "done".equals(sound("working", "done"))
        && sound(null, "blocked") == null && sound("idle", "working") == null && sound("blocked", "blocked") == null && sound("done", "idle") == null, "sound");
    var mono = normalizeSvg("<svg fill=\"currentColor\" height=\"1em\" style=\"flex:none\" viewBox=\"0 0 24 24\" width=\"1em\"><path d=\"M1 1\"/></svg>", "#aabbcc");
    check(mono.equals("<svg fill=\"#aabbcc\" viewBox=\"0 0 24 24\" width=\"16\" height=\"16\"><path d=\"M1 1\"/></svg>"), mono);
    var bare = normalizeSvg("<svg viewBox=\"0 0 24 24\"><path d=\"M1 1\"/></svg>", "#aabbcc");
    check(bare.startsWith("<svg viewBox=\"0 0 24 24\" fill=\"#aabbcc\" width=\"16\""), bare);
    var color = normalizeSvg("<svg width=\"24\" height=\"24\"><path fill=\"#D97757\"/></svg>", "#aabbcc");
    check(color.equals("<svg width=\"16\" height=\"16\"><path fill=\"#D97757\"/></svg>"), color);
    var l = new Launcher("Fable\tx", "claude", "claude --model fable\t'a b'");
    check(Launcher.load(l.save()).equals(new Launcher("Fable x", "claude", l.command())), l.save());
    check(newClaude("claude") && newClaude("claude --model opus") && !newClaude("claude -c") && !newClaude("claude --resume x")
        && !newClaude("claude --model opus --session-id=x") && !newClaude("codex -m x") && !newClaude("claudex"), "newClaude");
    check(newAgy("agy") && newAgy("agy --model gemini-4-neon --effort high") && !newAgy("agy -c") && !newAgy("agy --conversation x")
        && !newAgy("agy -i 'do it'") && !newAgy("agy --model x --log-file=y") && !newAgy("agyx") && !newClaude("agy"), "newAgy");
    var agy = "agy --model m --log-file '/c/airhc/agy-1.log'";
    var m = AGY_LOG.matcher(agy);
    check(m.find() && m.group(1).equals("/c/airhc/agy-1.log"), "agy log path");
    var log = "I1 server.go] Streaming conversation bac17630-d915-453b-8fc9-6050c99d1641\nI2 Streaming conversation 22a1d1da-84db-4d29-9b4e-ea5db8106f7b\n";
    check(withConversation(agy, log).equals(agy + " --conversation 22a1d1da-84db-4d29-9b4e-ea5db8106f7b") && withConversation(agy, "").equals(agy), "agy resumes the last conversation");
    check(newCodex("codex") && newCodex("codex -m gpt-6.2-sol -c model_reasoning_effort=high") && !newCodex("codex resume --last")
        && !newCodex("codex -m x exec hi") && !newCodex("codexx") && !newClaude("codex"), "newCodex");
    var u1 = "01a23135-d2fc-7041-9296-8f1e3580e5b7";
    var u2 = "01a23136-0000-7000-8000-000000000000";
    var relabels = codexRelabels("{\"result\":{\"terminals\":["
        + "{\"address\":\"t1\",\"cwd\":\"/x\",\"pid\":5,\"foreground\":{\"name\":\"codex\",\"pid\":9},\"labels\":{\"airhc.resume\":\"5 codex -m m\"}},"            // first conversation
        + "{\"address\":\"t2\",\"cwd\":\"/x\",\"pid\":5,\"foreground\":{\"name\":\"codex\",\"pid\":8},\"labels\":{\"airhc.resume\":\"5 codex -m m resume " + u1 + "\"}}," // /clear
        + "{\"address\":\"t3\",\"cwd\":\"/x\",\"pid\":5,\"foreground\":{\"name\":\"codex\",\"pid\":9},\"labels\":{\"airhc.resume\":\"5 codex resume " + u2 + "\"}},"  // up to date
        + "{\"address\":\"t4\",\"cwd\":\"/x\",\"pid\":7,\"foreground\":{\"name\":\"codex\",\"pid\":9},\"labels\":{\"airhc.resume\":\"5 codex\"}},"                // lost: resume first
        + "{\"address\":\"t5\",\"cwd\":\"/x\",\"pid\":5,\"foreground\":{\"name\":\"bash\",\"pid\":5},\"labels\":{\"airhc.resume\":\"5 codex\"}},"                 // codex exited
        + "{\"address\":\"t6\",\"cwd\":\"/x\",\"pid\":5,\"foreground\":{\"name\":\"codex\",\"pid\":7},\"labels\":{\"airhc.resume\":\"5 codex\"}},"                // no conversation yet
        + "{\"address\":\"t7\",\"cwd\":\"/x\",\"pid\":5,\"foreground\":{\"name\":\"codex\",\"pid\":9},\"labels\":{\"airhc.resume\":\"5 claude --resume u\"}}]}}",
        "/x", pid -> pid.equals("9") ? u2 : pid.equals("8") ? u2 : null);
    check(relabels.equals(List.of(new Relabel("t1", "5 codex -m m resume " + u2), new Relabel("t2", "5 codex -m m resume " + u2))), relabels);
    try { // the real /proc: an open newer rollout (a sub-agent's) loses to the older one
      var dir = Files.createTempDirectory(Path.of("/var/tmp"), "airhc-selfcheck-");
      try (var older = Files.newOutputStream(dir.resolve("rollout-2026-12-01T15-45-40-" + u1 + ".jsonl"));
           var newer = Files.newOutputStream(dir.resolve("rollout-2026-12-01T15-50-00-" + u2 + ".jsonl"))) {
        var found = codexSession(String.valueOf(ProcessHandle.current().pid()));
        check(u1.equals(found), "codexSession " + found);
      }
    } catch (java.io.IOException e) {
      throw new AssertionError(e);
    }
    var lost = lost("{\"result\":{\"terminals\":["
        + "{\"address\":\"t1\",\"cwd\":\"/x\",\"pid\":7,\"labels\":{\"airhc.resume\":\"5 claude --model opus --resume u\"}},"   // new shell: resume
        + "{\"address\":\"t2\",\"cwd\":\"/x\",\"pid\":5,\"labels\":{\"airhc.resume\":\"5 claude --resume v\"}},"             // same shell: /exit, leave it
        + "{\"address\":\"t3\",\"cwd\":\"/y\",\"pid\":7,\"labels\":{\"airhc.resume\":\"5 claude --resume w\"}},"             // another project
        + "{\"address\":\"t4\",\"cwd\":\"/x\",\"pid\":null,\"labels\":{\"airhc.resume\":\"5 claude --resume z\"}},"          // no shell yet
        + "{\"address\":\"t5\",\"cwd\":\"/x\",\"pid\":7,\"labels\":{}},"
        + "{\"address\":\"t6\",\"cwd\":\"/x\",\"pid\":7,\"labels\":{\"airhc.resume\":\"5 claude --resume s\",\"airhc.stopped\":\"Fix\"}}]}}", "/x"); // stopped: stays
    check(lost.equals(List.of(new Lost("t1", "7", "claude --model opus --resume u"))), lost);
    var stop = parse("{\"result\":{\"terminals\":["
        + "{\"address\":\"s1\",\"pid\":5,\"cwd\":\"/x\",\"title\":\"me@host: ~\",\"foreground\":{\"name\":\"bash\",\"pid\":5},\"status\":null,\"status_ms\":" + now + ","
        + "\"labels\":{\"airhc.resume\":\"5 claude --model opus --resume u\",\"airhc.stopped\":\"1700000000000 Fix login\"}},"        // stopped
        + "{\"address\":\"s2\",\"pid\":5,\"cwd\":\"/x\",\"title\":\"Agent\",\"foreground\":{\"name\":\"claude\",\"pid\":6},\"status\":{\"app\":\"claude-code\",\"state\":\"idle\"},"
        + "\"labels\":{\"airhc.resume\":\"5 claude --resume u\",\"airhc.stopped\":\"Old\"}},"                                       // running again
        + "{\"address\":\"s3\",\"pid\":5,\"cwd\":\"/x\",\"title\":\"vim\",\"foreground\":{\"name\":\"vim\",\"pid\":6},\"status\":null,"
        + "\"labels\":{\"airhc.resume\":\"5 claude --resume u\"}},"                                                                 // shell busy
        + "{\"address\":\"s4\",\"pid\":5,\"cwd\":\"/x\",\"title\":\"me@host: ~\",\"foreground\":{\"name\":\"bash\",\"pid\":5},\"status\":null,\"status_ms\":7,"
        + "\"labels\":{\"airhc.stopped\":\"Old format\"}}]}}");                                                                     // stopped by 0.31 before the time was kept
    check(stop.get(0).resume().equals("claude --model opus --resume u") && stop.get(0).app().equals("claude") && stop.get(0).title().equals("Fix login")
        && stop.get(0).activeMs() == 1700000000000L && stop.get(3).title().equals("Old format") && stop.get(3).activeMs() == 7
        && stop.get(1).resume().isEmpty() && stop.get(1).title().equals("Agent") && stop.get(2).resume().isEmpty(), stop);
    check("claude --model opus --resume n".equals(resumeCommand("claude", "claude --model opus --resume o", "n"))
        && "claude --resume n".equals(resumeCommand("claude", "", "n")) && "claude --resume n".equals(resumeCommand("claude", "codex -m x", "n"))
        && "claude --resume o".equals(resumeCommand("claude", "claude --resume o", null))
        && "codex -m m resume n".equals(resumeCommand("codex", "codex -m m resume o", "n")) && "codex -m m resume n".equals(resumeCommand("codex", "codex -m m", "n"))
        && resumeCommand("codex", "", null) == null && "agy --log-file '/l'".equals(resumeCommand("agy", "agy --log-file '/l'", null))
        && resumeCommand("grok", "", null) == null && resumeCommand("claudex", "claude x", "n") == null, "resumeCommand");
    check(sound("working", "") == null, "no sound for a stopped agent");
    var old = now - DEFAULT_IDLE_HOURS * HOUR_MS;
    var aged = List.of(new Term("a1", "claude", "claude", "x", "/x", "idle", old, "", ""),        // idle 12 h: stop
        new Term("a2", "codex", "codex", "x", "/x", "blocked", old - day, "", ""),                  // waits a day: stop
        new Term("a3", "claude", "claude", "x", "/x", "working", old - day, "", ""),                // working all day: busy
        new Term("a4", "claude", "claude", "x", "/x", "done", old + 60_000, "", ""),                // 11 h 59 m: not yet
        new Term("a5", "bash", "bash", "x", "/x", "", old - day, "", ""),                           // a shell
        new Term("a6", "claude", "bash", "x", "/x", "", old - day, "", "claude --resume u"));       // stopped already
    check(stale(aged, now, DEFAULT_IDLE_HOURS * HOUR_MS).equals(aged.subList(0, 2)), stale(aged, now, DEFAULT_IDLE_HOURS * HOUR_MS));
    check(stale(aged, now, 13 * HOUR_MS).equals(aged.subList(1, 2)), "13 h: only the day-old one");
    check(claudeResume("claude --model opus --resume " + u1, id -> false).equals("claude --model opus --session-id " + u1)
        && claudeResume("claude --resume " + u1, id -> false).equals("claude --session-id " + u1)
        && claudeResume("claude --resume " + u1, id -> true).equals("claude --resume " + u1)
        && claudeResume("codex resume " + u1, id -> false).equals("codex resume " + u1), "claudeResume");
    var home = System.getProperty("user.home");
    try {
      var dir = Files.createTempDirectory(Path.of("/var/tmp"), "airhc-selfcheck-");
      Files.createDirectories(dir.resolve(".claude/sessions"));
      Files.writeString(dir.resolve(".claude/sessions/7.json"), "{\"pid\":7,\"sessionId\":\"" + u1 + "\"}");
      Files.writeString(dir.resolve(".claude/sessions/8.json"), "{\"pid\":8,\"sessionId\":\"x; rm y\"}");
      System.setProperty("user.home", dir.toString());
      check(u1.equals(claudeSession("7")) && claudeSession("8") == null && claudeSession("9") == null, "claudeSession");
    } catch (java.io.IOException e) {
      throw new AssertionError(e);
    } finally {
      System.setProperty("user.home", home);
    }
    System.out.println("self-check ok");
  }

  static void check(boolean ok, Object what) {
    if (!ok) throw new AssertionError(what);
  }
}
