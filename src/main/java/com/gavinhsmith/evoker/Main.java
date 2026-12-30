package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;
import static com.gavinhsmith.evoker.Compat.setOf;
import static com.gavinhsmith.evoker.Compat.mapOf;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.Console;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class Main {
    static final String VERSION =
            Compat.orElse(Main.class.getPackage().getImplementationVersion(), "dev");

    private static final String USAGE = "usage: evoker <command>\n"
            + "\n"
            + "pack commands (in the pack folder; they never install anything):\n"
            + "  create <name> <loader> [game_version] [--side client|server|both] [--author <name>]\n"
            + "      [--description <text>] [--git]\n"
            + "                         start a pack (loader: vanilla, fabric, quilt, neoforge, paper, purpur, spigot)\n"
            + "  add <source:name>[@version]... [--type <type>] [--side <side>] [--optional] [--group <name>] [--force]\n"
            + "      [--exclude <dependency>,...]\n"
            + "                         add content (sodium modrinth:lithium@0.14.3 hangar:ViaVersion); --force adds\n"
            + "                         it even if some of its dependencies can't be resolved\n"
            + "  add url:<name> <url> --type <type> [--side <side>] [--optional] [--group <name>]\n"
            + "                         add a file from a URL\n"
            + "  add curseforge:<name> [--type <type>]\n"
            + "                         find the CurseForge file for the pack, to download yourself (adds nothing)\n"
            + "  jvm [client|server] [memory <size> | args <flag>...]\n"
            + "                         suggest memory and Java flags for running the pack\n"
            + "  remove <name>          remove content and whatever only it needed\n"
            + "  list [--type <type>] [--output=text|json]\n"
            + "                         show the game and content: versions, pins, sides, dependencies\n"
            + "  lock [--dry-run [--output=text|json]]\n"
            + "                         record what you changed in evoker.json or the override folders, updating nothing else\n"
            + "  update [name] [--dry-run [--output=text|json]]\n"
            + "                         move \"latest\" entries (and the build) to their newest versions\n"
            + "  upgrade [game_version] [--pinned|--keep-pinned] [--dry-run [--output=text|json]]\n"
            + "                         move to a game version (default: newest) and everything to its newest version\n"
            + "  check [<pack-url>] [--online] [--output=text|json]\n"
            + "                         look for mistakes before publishing (changes nothing; exits with 1 if there are\n"
            + "                         errors), or in a published pack, comparing it with this folder; --online also asks\n"
            + "                         whether every download is still there\n"
            + "  changelog <pack-url> [--write [--force]] | changelog --latest\n"
            + "                         what changed since the pack was published, with what each update brings; --write\n"
            + "                         drafts UPDATE.md from it, --force replacing the one there; --latest shows what\n"
            + "                         evoker update would bring instead (changes nothing)\n"
            + "  zip [file.zip]         zip the pack to install from disk or publish as a zip URL\n"
            + "  migrate                update the pack's files from an older evoker's format to this one's\n"
            + "  serve [--port <port>] [--url <url>]  host the pack over plain HTTP (default port 8080) until Ctrl+C;\n"
            + "                         --url: its public address (e.g. https:// behind a proxy), for /prism.zip\n"
            + "  export mrpack [file.mrpack] | export packwiz [folder]\n"
            + "                         write the pack as a Modrinth modpack or a packwiz pack\n"
            + "  export prism <pack-url> [file.zip] [--full]\n"
            + "                         write a Prism Launcher instance that updates from pack-url, with evoker inside;\n"
            + "                         --full puts the pack's files in it too, for players with a slow connection\n"
            + "  import <pack> [--options-txt]\n"
            + "                         start a pack from a modpack: .mrpack (file, URL, Modrinth slug), packwiz (pack.toml\n"
            + "                         or its folder) or a Prism instance (its folder, a zip of it, or prism:<name>)\n"
            + "\n"
            + "server commands (in the server folder):\n"
            + "  server install <pack> [--accept-eula]\n"
            + "                         install a pack (URL, folder or .zip) as a server in this folder\n"
            + "  server sync [--dry-run [--output=text|json]]\n"
            + "                         fetch the pack again and apply its changes\n"
            + "  server start           sync (see syncOnStart), then run the server\n"
            + "  server command         print the command that starts the server (for systemd, Docker, panels)\n"
            + "\n"
            + "client commands:\n"
            + "  install <pack>         install a pack (URL, folder or .zip) as a new Prism Launcher instance\n"
            + "                         (same as client install); its first launch downloads the pack\n"
            + "  client sync <pack>     install the pack's newest version (Prism runs this before every launch)\n"
            + "  client options <pack>  choose the pack's optional content again\n"
            + "\n"
            + "  config [setting] [value] [--user]\n"
            + "                         show or change evoker's own settings (this server's, or with --user yours)\n"
            + "  self-update [--beta | --release] [--version <version>] [--dry-run]\n"
            + "                         update evoker itself; --beta switches to the newest beta, --release back;\n"
            + "                         --version installs that release, or with --beta that beta\n"
            + "  version, -v            print the evoker version\n"
            + "  help, -h               print this list\n";

    /** USAGE with its headings and commands picked out. */
    private static String usage() {
        return Arrays.stream(USAGE.split("\n")).map(line -> {
            if (line.matches("\\S.*:")) return Terminal.bold(line);
            java.util.regex.Matcher command = java.util.regex.Pattern.compile("  ([a-z].*?)(  .*)?").matcher(line);
            return command.matches() ? "  " + Terminal.cyan(command.group(1)) + Compat.orElse(command.group(2), "") : line;
        }).collect(Collectors.joining("\n", "", "\n"));
    }

    /** Plugin servers: their packs default to server-only, and their clients are vanilla. */
    static final List<String> PLUGIN_LOADERS = listOf("paper", "purpur", "spigot");

    private static final Path TEMP = Paths.get(System.getProperty("java.io.tmpdir"));

    private final Path dir;
    private final Http http = new Http();
    private final Server server;
    private final Modrinth modrinth;
    private final CurseForge curseforge;
    private final Map<String, Source> sources;
    private final Resolver resolver;

    Main(Path dir, Apis apis) {
        this.dir = dir;
        Http lookups = Http.patient();
        this.server = new Server(lookups, apis);
        this.modrinth = new Modrinth(lookups, apis.modrinth());
        this.curseforge = new CurseForge(lookups, apis.cfwidget());
        this.sources = mapOf("modrinth", modrinth, "hangar", new Hangar(lookups, apis.hangar()), "url", new UrlSource());
        this.resolver = new Resolver(sources);
    }

    public static void main(String[] args) {
        // serve listens on IPv4 only. Java otherwise listens on IPv6 (both stacks), and WSL 2 forwards such a server
        // to Windows' [::1] only, while Java on Windows (an instance's evoker) connects to localhost as 127.0.0.1.
        // It must be set before any networking starts, so here.
        if (args.length > 0 && args[0].equals("serve")) System.setProperty("java.net.preferIPv4Stack", "true");
        System.exit(run(Paths.get("").toAbsolutePath(), Apis.DEFAULT, args));
    }

    /** Runs one command in dir and returns the exit code. */
    static int run(Path dir, Apis apis, String... args) {
        if (args.length == 0) {
            System.err.print(usage());
            return 1;
        }
        Main main = new Main(dir, apis);
        try {
            List<String> rest = new ArrayList<>();
            Map<String, String> flags = new HashMap<>();
            if (args[0].equals("jvm")) rest.addAll(Arrays.asList(args).subList(1, args.length)); // Java's flags, not ours
            else flags = flags(Arrays.asList(args).subList(1, args.length), rest);
            String output = flags.getOrDefault("--output", "text");
            if (!output.equals("text") && !output.equals("json")) throw new EvokerException("--output must be text or json");
            boolean dryRun = flags.containsKey("--dry-run");
            if (output.equals("json") && !args[0].equals("list") && !args[0].equals("check") && !dryRun) {
                throw new EvokerException("--output=json only works with list, check and --dry-run");
            }
            switch (args[0]) {
                case "create":
                    main.create(rest, flags);
                    break;
                case "add":
                    main.add(rest, flags);
                    break;
                case "remove":
                    main.remove(arg(rest, 0, "remove <name>"));
                    break;
                case "list":
                    if (!rest.isEmpty()) throw new EvokerException("usage: evoker list [--type <type>] [--output=text|json]");
                    String listed = main.list(flags.get("--type"), output);
                    if (output.equals("json")) Terminal.json(listed);
                    else Terminal.out(listed);
                    break;
                case "check":
                    if (rest.size() > 1) throw new EvokerException("usage: evoker check [<pack-url>] [--online] [--output=text|json]");
                    return main.check(rest.isEmpty() ? null : rest.get(0), flags.containsKey("--online"), output);
                case "changelog":
                    boolean latest = flags.containsKey("--latest");
                    if (rest.size() != (latest ? 0 : 1) || latest && flags.containsKey("--write")) {
                        throw new EvokerException("usage: evoker changelog <pack-url> [--write [--force]], or evoker changelog --latest");
                    }
                    if (latest) main.changelogLatest();
                    else main.changelog(rest.get(0), flags.containsKey("--write"), flags.containsKey("--force"));
                    break;
                case "lock":
                    if (!rest.isEmpty()) throw new EvokerException("usage: evoker lock [--dry-run]");
                    main.lock(dryRun, output);
                    break;
                case "update":
                    if (rest.size() > 1) throw new EvokerException("usage: evoker update [name] [--dry-run]");
                    main.update(rest.isEmpty() ? null : rest.get(0), dryRun, output);
                    break;
                case "upgrade": {
                    if (flags.containsKey("--pinned") && flags.containsKey("--keep-pinned")) {
                        throw new EvokerException("--pinned and --keep-pinned contradict each other");
                    }
                    Boolean pinned = flags.containsKey("--pinned") ? Boolean.TRUE
                            : flags.containsKey("--keep-pinned") ? Boolean.FALSE : null;
                    if (rest.size() > 1) throw new EvokerException("usage: evoker upgrade [game_version] [--dry-run]");
                    main.upgrade(rest.isEmpty() ? null : rest.get(0), pinned, dryRun, output);
                    break;
                }
                case "jvm":
                    Terminal.out(main.jvm(rest));
                    break;
                case "zip":
                    main.zip(rest.isEmpty() ? null : rest.get(0));
                    break;
                case "migrate":
                    main.migrate();
                    break;
                case "serve":
                    main.serve(flags.getOrDefault("--port", "8080"), flags.get("--url"));
                    break;
                case "export":
                    main.export(rest, flags.containsKey("--full"));
                    break;
                case "import":
                    main.importPack(arg(rest, 0, "import <file.mrpack | url | modrinth-slug | pack.toml"
                        + " | prism-instance | prism:<name>> [--options-txt]"), flags.containsKey("--options-txt"));
                    break;
                case "install":
                    main.install(rest, flags, false);
                    break;
                case "server": {
                    ServerFolder folder = new ServerFolder(dir, main.http);
                    switch (arg(rest, 0, "server install | start | sync | command")) {
                        case "install":
                            main.install(rest.subList(1, rest.size()), flags, true);
                            break;
                        case "start":
                            return folder.start();
                        case "sync":
                            folder.sync(dryRun, output);
                            break;
                        case "command":
                            Terminal.out(folder.command().stream()
                                    .map(a -> shellQuote(a, System.getProperty("os.name").startsWith("Windows"))).collect(Collectors.joining(" ")));
                            break;
                        default:
                            throw new EvokerException("usage: evoker server install | start | sync | command");
                    }
                    break;
                }
                case "client":
                    switch (arg(rest, 0, "client install | sync | options <pack>")) {
                        case "install":
                            main.install(rest.subList(1, rest.size()), flags, false);
                            break;
                        // "update": the pre-launch command of older instances; sync rewrites it to "client sync".
                        case "sync":
                        case "update":
                            return PrismInstance.sync(main.http, apis.github(), arg(rest, 1, "client sync <pack>"));
                        case "options":
                            PrismInstance.options(main.http, arg(rest, 1, "client options <pack>"));
                            break;
                        default:
                            throw new EvokerException("usage: evoker client install | sync | options <pack>");
                    }
                    break;
                case "config":
                    Terminal.out(main.config(rest, flags.containsKey("--user")));
                    break;
                case "self-update":
                    boolean beta = flags.containsKey("--beta"), release = flags.containsKey("--release");
                    if (beta && release) throw new EvokerException("--beta and --release contradict each other");
                    SelfUpdate.run(main.http, apis.github(), jar(), VERSION, beta ? Boolean.TRUE : release ? Boolean.FALSE : null,
                            flags.get("--version"), dryRun);
                    break;
                case "version":
                case "-v":
                case "--version":
                    System.out.println("evoker " + VERSION);
                    break;
                case "help":
                case "-h":
                case "--help":
                    System.out.print(usage());
                    break;
                default:
                    throw new EvokerException("unknown command: " + args[0] + " (evoker help lists them)");
            }
            return 0;
        } catch (EvokerException e) {
            Terminal.err(Terminal.red("error:") + " " + e.getMessage());
            return 1;
        } finally {
            Terminal.clear();
        }
    }

    private static final Set<String> VALUE_FLAGS = setOf("--type", "--side", "--output", "--port", "--url", "--group", "--exclude", "--version", "--author",
            "--description");
    private static final Set<String> SWITCHES = setOf("--git", "--optional", "--pinned", "--keep-pinned",
            "--accept-eula", "--user", "--dry-run", "--options-txt", "--force", "--beta", "--release", "--full", "--online", "--write", "--latest");

    /** Splits args into positional (added to positional) and flags: --flag value, --flag=value, or a bare switch. */
    static Map<String, String> flags(List<String> args, List<String> positional) {
        Map<String, String> flags = new HashMap<>();
        for (int i = 0; i < args.size(); i++) {
            String a = args.get(i);
            if (!a.startsWith("--")) {
                positional.add(a);
                continue;
            }
            int eq = a.indexOf('=');
            String name = eq < 0 ? a : a.substring(0, eq);
            if (SWITCHES.contains(name)) {
                if (eq >= 0) throw new EvokerException(name + " takes no value");
                flags.put(name, "");
            } else if (!VALUE_FLAGS.contains(name)) {
                throw new EvokerException("unknown option " + name);
            } else if (eq >= 0) {
                flags.put(name, a.substring(eq + 1));
            } else if (i + 1 < args.size()) {
                flags.put(name, args.get(++i));
            } else {
                throw new EvokerException(name + " needs a value");
            }
        }
        return flags;
    }

    private static String arg(List<String> args, int i, String usage) {
        if (args.size() <= i) throw new EvokerException("usage: evoker " + usage);
        return args.get(i);
    }

    /** The running evoker.jar (the classes folder when run from a build). */
    static Path jar() {
        try {
            return Paths.get(Main.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toAbsolutePath();
        } catch (java.net.URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    static void log(String message) {
        Terminal.out(Terminal.live ? message : "evoker: " + message);
    }

    /** Something that takes a while: on a terminal it is shown while it goes on, elsewhere it is a line of its own. */
    static void step(String message) {
        if (Terminal.live) Terminal.status(message);
        else log(message);
    }

    static void dryRun() {
        log(Terminal.dim("nothing was changed (--dry-run)"));
    }

    static void warn(String message) {
        Terminal.err((Terminal.live ? "" : "evoker: ") + Terminal.yellow("warning:") + " " + message);
    }

    /** create <name> <loader> [game_version] [--side client|server|both] [--author] [--description] [--git] */
    void create(List<String> positional, Map<String, String> flags) {
        String usage = "create <name> <loader> [game_version] [--side client|server|both] [--author <name>]"
                + " [--description <text>] [--git]";
        String side = flags.get("--side");
        String name = arg(positional, 0, usage);
        String loader = arg(positional, 1, usage).toLowerCase();
        if (positional.size() > 3) throw new EvokerException("usage: evoker " + usage);
        String version = positional.size() == 3 ? positional.get(2) : null;
        if (side != null && !Manifest.SIDES.contains(side)) throw new EvokerException("--side is client, server or both, not " + side);
        if (Files.exists(dir.resolve(Manifest.FILE))) throw new EvokerException(Manifest.FILE + " already exists in " + dir);
        if (!Manifest.LOADERS.contains(loader)) throw new EvokerException("unknown loader " + loader + "; one of " + Manifest.LOADERS);
        if (side == null) side = PLUGIN_LOADERS.contains(loader) ? "server" : "both";
        if (version == null) version = server.latestRelease();

        Manifest manifest = new Manifest(name, side, new Manifest.Game(version, loader, null), null)
                .withAbout(flags.get("--author"), flags.get("--description"));
        Lock lock = lock(manifest, Lock.empty(), key -> false, false);
        manifest.write(dir);
        lock.write(dir);
        log("created " + name + " (" + side + "): " + loader + " " + version
                + (lock.game().build() == null ? "" : " build " + lock.game().build()));
        if (flags.containsKey("--git")) initGit();
    }

    private void initGit() {
        if (Files.exists(dir.resolve(".git"))) return;
        try {
            Process p = new ProcessBuilder("git", "init").directory(dir.toFile())
                    .redirectOutput(ProcessBuilder.Redirect.INHERIT).redirectError(ProcessBuilder.Redirect.INHERIT)
                    .start();
            p.getOutputStream().close(); // git needs no input; don't hand it ours
            if (p.waitFor() != 0) warn("git init failed");
        } catch (IOException e) {
            warn("git not found; skipping git init");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new EvokerException("interrupted", e);
        }
    }

    /**
     * add <source:name>[@version]... [--type] [--side] [--optional] [--group] [--exclude], or add url:<name> <url> --type <type>. Several
     * entries are resolved together (fewer requests), get the same flags, and are added all or none.
     */
    void add(List<String> positional, Map<String, String> flags) {
        String ref = arg(positional, 0, "add <source:name>[@version]...");
        if (ref.startsWith("url:")) {
            url(ref.substring(4), positional, flags);
            return;
        }
        if (ref.startsWith("curseforge:")) {
            if (positional.size() > 1) throw new EvokerException("look up CurseForge projects one at a time: evoker add " + ref);
            curseforge(ref.substring("curseforge:".length()), flags.get("--type"));
            return;
        }
        if (ref.startsWith("https://") || ref.startsWith("http://")) {
            throw new EvokerException("for a file from a URL, use: evoker add url:<name> <url> --type <type>");
        }
        Map<String, Manifest.Content> entries = new LinkedHashMap<>();
        for (String r : positional) {
            if (r.startsWith("url:") || r.startsWith("https://") || r.startsWith("http://")) {
                throw new EvokerException("add files from a URL one at a time: evoker add url:<name> <url> --type <type>");
            }
            if (r.startsWith("curseforge:")) {
                throw new EvokerException("look up CurseForge projects one at a time: evoker add " + r);
            }
            int at = r.indexOf('@');
            String version = at > 0 ? r.substring(at + 1) : "latest";
            if (version.isEmpty()) throw new EvokerException("usage: evoker add <source:name>[@version]...");
            String key = Manifest.key(at > 0 ? r.substring(0, at) : r);
            Manifest.Content entry = new Manifest.Content(version, flags.get("--side"), flags.containsKey("--optional"),
                    flags.get("--type"), null, flags.containsKey("--force"), flags.get("--group"),
                    flags.containsKey("--exclude") ? Arrays.asList(flags.get("--exclude").split("\\s*,\\s*")) : null);
            if (entries.put(key, entry) != null) throw new EvokerException(key + " is there twice");
        }
        change(content -> content.putAll(entries), entries::containsKey, entries.keySet());
    }

    /**
     * add curseforge:<name>: says which file to download, and how to add it. Always fails, as it adds nothing: a script
     * shouldn't go on as if it had.
     */
    private void curseforge(String ref, String type) {
        if (type != null) Manifest.checkType(type);
        Manifest.Game game = Manifest.read(dir).game();
        CurseForge.Found found = curseforge.find(ref, type, game);
        log(found.title() + " on CurseForge, newest for " + game.loader() + " " + game.version() + ": " + found.file() + " ("
                + found.release() + ", " + found.date() + ")");
        log("  " + found.page());
        String title = modrinthTitle(found, game);
        if (title != null) {
            log("Modrinth has a project with the same name, " + title + ". If it's the same one, add that instead:");
            log("  evoker add modrinth:" + found.slug());
        }
        String side = Manifest.defaultSides(found.type()) != null ? ""
                : " --side " + (found.sides() == null ? "<client|server|both>" : found.sides().size() == 2 ? "both" : found.sides().get(0));
        log((title == null ? "To add it" : "Otherwise") + ", download it there, put it online if its license allows that, and run:");
        log("  evoker add url:" + found.slug() + " <url> --type " + found.type() + side);
        throw new EvokerException("nothing was added: evoker can't download from CurseForge");
    }

    /** The title of the Modrinth project with the same slug and type, if it has a version for the pack; or null. */
    private String modrinthTitle(CurseForge.Found found, Manifest.Game game) {
        try {
            Manifest.Content latest = new Manifest.Content("latest", null, false, found.type(), null, null, null, null);
            return Compat.orElse(modrinth.resolve(found.slug(), latest, null, game).entry().title(), found.slug());
        } catch (EvokerException e) {
            return null; // not there, or not for this game; the CurseForge file is still the answer
        }
    }

    /** add url:<name> <url> --type <type> [--side] [--optional] [--group] */
    private void url(String name, List<String> positional, Map<String, String> flags) {
        String usage = "add url:<name> <url> --type <type> [--side <side>] [--optional] [--group <name>]";
        String url = arg(positional, 1, usage), type = flags.get("--type");
        if (type == null || positional.size() > 2) throw new EvokerException("usage: evoker " + usage);
        if (flags.containsKey("--force")) throw new EvokerException("--force is for entries with dependencies; url entries have none");
        if (flags.containsKey("--exclude")) throw new EvokerException("--exclude is for entries with dependencies; url entries have none");
        if (!name.matches("[A-Za-z0-9._-]+")) {
            throw new EvokerException("a url entry's name can only use letters, digits, '.', '_' and '-'");
        }
        if (!url.startsWith("https://") && !url.startsWith("http://")) throw new EvokerException(url + " is not an http(s) URL");
        Manifest.checkType(type);
        String side = flags.get("--side");
        if (side == null && Manifest.defaultSides(type) == null) {
            throw new EvokerException("a " + type + " from a URL needs --side (client, server or both)");
        }
        if (url.startsWith("http://")) warn("downloading over plain http; anyone on the network could swap the file");
        String key = "url:" + name;
        Manifest.Content entry = new Manifest.Content(null, side, flags.containsKey("--optional"), type, url, null,
                flags.get("--group"), null);
        change(content -> content.put(key, entry), key::equals, setOf());
    }

    /** jvm [client|server] [memory <size> | args <flag>...]: the pack's suggestions for running the game. */
    String jvm(List<String> args) {
        String usage = "usage: evoker jvm [client | server] [memory <size|default> | args <flag...|default>]";
        Manifest manifest = Manifest.read(dir);
        if (args.size() == 2 || args.size() > 3 && !args.get(1).equals("args")) throw new EvokerException(usage);
        if (!args.isEmpty()) {
            String side = args.get(0);
            if (!side.equals("client") && !side.equals("server")) throw new EvokerException(usage);
            if (!manifest.sides().contains(side)) throw new EvokerException("this is a " + manifest.side() + " pack");
            if (args.size() > 1) {
                Jvm.Options have = Jvm.of(manifest, side), options;
                List<String> values = args.get(2).equals("default") ? listOf() : args.subList(2, args.size());
                if (args.get(1).equals("args")) options = new Jvm.Options(have.memory(), values);
                else if (args.get(1).equals("memory")) options = new Jvm.Options(values.isEmpty() ? null : values.get(0), have.args());
                else throw new EvokerException(usage);
                manifest = manifest.withJvm(new Jvm(side.equals("client") ? options : Jvm.of(manifest, "client"),
                        side.equals("server") ? options : Jvm.of(manifest, "server")));
                manifest.write(dir);
            }
        }
        Manifest m = manifest;
        return (args.isEmpty() ? m.sides() : listOf(args.get(0))).stream()
                .map(side -> side + ": " + Jvm.of(m, side).describe()).collect(Collectors.joining("\n"));
    }

    /** arg so that a shell takes it as one word and runs nothing in it: flags may come from a pack. */
    static String shellQuote(String arg, boolean windows) {
        if (arg.matches("[\\w@%+=:,./\\\\-]+") && (windows || arg.indexOf('\\') < 0)) return arg;
        return windows ? '"' + arg + '"' : "'" + arg.replace("'", "'\\''") + "'";
    }

    void remove(String ref) {
        Manifest manifest = Manifest.read(dir);
        String key = Manifest.key(ref);
        if (!manifest.content().containsKey(key)) {
            Lock.Entry dep = Lock.read(dir).content().get(key);
            throw new EvokerException(key + " is not in " + Manifest.FILE
                    + (dep != null && dep.requiredBy() != null ? " (it is required by " + dep.requiredBy() + ")" : ""));
        }
        change(content -> content.remove(key), k -> false, setOf());
    }

    /**
     * Edits evoker.json's content, resolves, writes both files (nothing, if resolving fails) and says what changed.
     * adding names the entries being added.
     */
    private void change(Consumer<Map<String, Manifest.Content>> edit, Predicate<String> refresh, Set<String> adding) {
        Manifest manifest = Manifest.read(dir);
        Map<String, Manifest.Content> content = new LinkedHashMap<>(manifest.content());
        edit.accept(content);
        Manifest updated = manifest.withContent(content);
        Lock before = Lock.read(dir);
        Lock after = lock(updated, before, refresh, false, adding);
        save(updated, after, manifest, before);
        if (changes(before, after, updated, setOf()).isEmpty()) {
            log(updated.equals(manifest) ? "nothing to change" : "updated " + Manifest.FILE + "; the content's versions stay the same");
        } else {
            printChanges(before, after, updated, setOf(), "text");
        }
    }

    private void save(Manifest manifest, Lock lock, Manifest oldManifest, Lock oldLock) {
        if (!manifest.equals(oldManifest)) manifest.write(dir);
        if (!lock.equals(oldLock)) lock.write(dir);
    }

    /**
     * check [<pack-url>] [--online] [--output=text|json]: what is wrong with the pack here, or with a published one
     * (a URL, folder or .zip); returns 1 if there are errors.
     */
    int check(String pack, boolean online, String output) {
        Check check;
        if (pack == null) {
            check = Check.run(dir, online ? Http.patient() : null);
        } else {
            check = Check.run(published(pack), Http.patient(), online, dir);
        }
        if (output.equals("json")) Terminal.json(check.json());
        else Terminal.out(check.text());
        return check.failed() ? 1 : 0;
    }

    /** A pack URL, or a folder or .zip on disk. */
    private Pack.Source published(String pack) {
        boolean url = pack.startsWith("https://") || pack.startsWith("http://");
        return Pack.Source.of(url ? pack : null, url ? null : dir.resolve(pack).toString());
    }

    /** changelog <pack-url> [--write [--force]]: what changed since the pack was published; --write drafts UPDATE.md. */
    void changelog(String pack, boolean write, boolean force) {
        Path file = dir.resolve(Pack.UPDATE);
        if (write && !force && Files.exists(file)) {
            throw new EvokerException(Pack.UPDATE + " already exists; add --force to replace it");
        }
        Pack here = new Pack(Manifest.read(dir), Lock.read(dir)), before = Pack.fetch(Http.patient(), published(pack));
        if (!before.manifest().name().equals(here.manifest().name())) {
            warn("the published pack has another name: " + before.manifest().name());
        }
        if (stale(here.manifest(), here.lock()) || !here.lock().content().keySet().containsAll(here.manifest().content().keySet())) {
            warn(Lock.FILE + " doesn't fit " + Manifest.FILE + ", so something may be missing here; run evoker lock first");
        }
        Changelog changelog = Changelog.of(before, here, Overrides.hashes(dir), sources);
        Terminal.out(changelog.isEmpty() ? "nothing changed since the published pack" : changelog.text("Since the published pack"));
        if (!write) return;
        String draft = changelog.draft();
        if (draft.isEmpty()) {
            log("nothing players would notice, so no " + Pack.UPDATE);
            return;
        }
        try {
            Files.write(file, draft.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new EvokerException("cannot write " + file + ": " + e.getMessage(), e);
        }
        log("drafted " + Pack.UPDATE + "; edit it before you publish, as players see it with the update");
    }

    /** changelog --latest: what update would change, without changing it. */
    void changelogLatest() {
        Manifest manifest = Manifest.read(dir);
        Lock before = Lock.read(dir), after = lock(manifest, before, key -> true, true);
        Changelog changelog = Changelog.of(new Pack(manifest, before), new Pack(manifest, after), after.overrideFiles(), sources);
        Terminal.out(changelog.isEmpty() ? "nothing to update" : changelog.text("evoker update would bring"));
        if (!changelog.isEmpty()) log(Terminal.dim("nothing was changed; evoker update does it"));
    }

    /**
     * lock [--dry-run]: makes the lock fit evoker.json and the override folders as they are now. What it already has
     * keeps its version; a different game version or loader looks up everything again.
     */
    void lock(boolean dryRun, String output) {
        Manifest manifest = Manifest.read(dir);
        Lock before = Lock.read(dir), after = lock(manifest, before, key -> false, false);
        if (!dryRun) save(manifest, after, manifest, before);
        printChanges(before, after, manifest, setOf(), output);
        if (output.equals("json")) return;
        Map<String, String> was = before.overrideFiles(), is = after.overrideFiles();
        Set<String> paths = new TreeSet<>(was.keySet());
        paths.addAll(is.keySet());
        paths.removeIf(path -> Objects.equals(was.get(path), is.get(path)));
        if (!paths.isEmpty()) {
            log(paths.size() + " override file" + (paths.size() == 1 ? "" : "s") + " changed: " + some(new ArrayList<>(paths)));
        }
        if (dryRun) dryRun();
    }

    /**
     * All "latest" entries and the build, or one entry (moving its pin, if pinned); dependencies keep their locks.
     * dryRun prints the changes without writing them.
     */
    void update(String ref, boolean dryRun, String output) {
        Manifest manifest = Manifest.read(dir);
        Lock before = Lock.read(dir);
        if (ref == null) {
            Lock after = lock(manifest, before, key -> true, true);
            if (!dryRun) save(manifest, after, manifest, before);
            printChanges(before, after, manifest, setOf(), output);
            if (dryRun && output.equals("text")) dryRun();
            return;
        }
        String key = Manifest.key(ref);
        Manifest.Content wanted = manifest.content().get(key);
        if (wanted == null) throw new EvokerException(key + " is not in " + Manifest.FILE);
        Map<String, Manifest.Content> content = new LinkedHashMap<>(manifest.content());
        if (wanted.pinned()) content.put(key, wanted.withVersion("latest"));
        Lock after = lock(manifest.withContent(content), before, key::equals, false);
        if (wanted.pinned()) content.put(key, wanted.withVersion(after.content().get(key).version()));
        Manifest updated = manifest.withContent(content);
        if (!dryRun) save(updated, after, manifest, before);
        printChanges(before, after, updated, setOf(), output);
        if (dryRun && output.equals("text")) dryRun();
    }

    /**
     * Moves the pack to a game version and every entry to its newest version for it; pinned entries too if
     * movePins (asked when null). Anything without a compatible version keeps its current one (warning); the
     * loader must have a build for the new version.
     */
    void upgrade(String version, Boolean movePins, boolean listOnly, String output) {
        Manifest manifest = Manifest.read(dir);
        Lock before = Lock.read(dir);
        if (version == null) version = server.latestRelease();
        List<String> pins = manifest.content().entrySet().stream().filter(e -> e.getValue().pinned())
                .map(Map.Entry::getKey).collect(Collectors.toList());
        boolean move = movePins != null ? movePins
                : listOnly || pins.isEmpty() || askAboutPins(pins);

        Map<String, Manifest.Content> content = new LinkedHashMap<>();
        manifest.content().forEach((key, c) -> content.put(key, c.pinned() && move ? c.withVersion("latest") : c));
        Manifest.Game game = manifest.game();
        Manifest target = manifest.withGame(new Manifest.Game(version, game.loader(), "latest")).withContent(content);
        Lock after = lock(target, before, key -> true, true);
        Set<String> kept = move ? setOf() : new HashSet<>(pins);
        if (listOnly) {
            printChanges(before, after, manifest, kept, output);
            if (output.equals("text")) dryRun();
            return;
        }
        // Write the new versions back into the pins that moved, and into a pinned build.
        Map<String, Manifest.Content> written = new LinkedHashMap<>();
        manifest.content().forEach((key, c) -> {
            Lock.Entry e = after.content().get(key);
            written.put(key, c.pinned() && move && e != null ? c.withVersion(e.version()) : c);
        });
        String build = game.build().equals("latest") ? "latest" : after.game().build();
        Manifest upgraded = manifest.withGame(new Manifest.Game(version, game.loader(), build)).withContent(written);
        save(upgraded, after, manifest, before);
        printChanges(before, after, upgraded, kept, "text");
    }

    private static boolean askAboutPins(List<String> pins) {
        String question = pins.size() + " pinned entries (" + String.join(", ", pins) + "): upgrade them too?";
        if (Terminal.console() == null) {
            warn(question + " No console to ask in, so no (pass --pinned or --keep-pinned to choose)");
            return false;
        }
        return ask(question);
    }

    /** A yes/no question on the console; no when there is no console to ask in. */
    static boolean ask(String question) {
        return ask(question, false);
    }

    /** ask, where just pressing Enter means otherwise. */
    static boolean ask(String question, boolean otherwise) {
        Console console = Terminal.console();
        if (console == null) return false;
        Terminal.clear();
        String answer = console.readLine("%s [%s] ", question, otherwise ? "Y/n" : "y/N");
        return yes(answer, otherwise);
    }

    /** What an answer means; null (the input ended) and anything unclear change nothing. */
    static boolean yes(String answer, boolean otherwise) {
        String a = answer == null ? "" : answer.trim().toLowerCase(java.util.Locale.ROOT);
        return a.startsWith("y") || otherwise && !a.startsWith("n");
    }

    /**
     * zip [file.zip]: the pack as a zip to install from disk or a zip URL: evoker.json, evoker.lock, the icon, README.md,
     * UPDATE.md and the override files (recorded in evoker.lock first, if they changed). The same pack always makes the same bytes.
     */
    void zip(String file) {
        Manifest manifest = Manifest.read(dir);
        Lock lock = lockForExport();
        Path zip = output(file, manifest, ".zip");
        TreeMap<String, byte[]> entries = new TreeMap<>();
        List<String> names = new ArrayList<>(listOf(Manifest.FILE, Lock.FILE));
        names.addAll(Pack.EXTRAS);
        for (String name : names) {
            if (Files.exists(dir.resolve(name))) entries.put(name, read(dir.resolve(name)));
        }
        lock.overrideFiles().keySet().forEach(path -> entries.put(path, read(Overrides.inside(dir, path))));
        writeZip(zip, entries);
        log("zipped " + manifest.name() + " to " + zip + " (" + entries.size() + " files)");
    }

    /**
     * export mrpack [file.mrpack] | export packwiz [folder] | export prism <pack-url> [file.zip] [--full]: the pack in another
     * launcher's format.
     */
    void export(List<String> args, boolean full) {
        String usage = "export mrpack [file.mrpack] | export packwiz [folder] | export prism <pack-url> [file.zip] [--full]";
        String format = arg(args, 0, usage);
        if (format.equals("prism")) {
            if (args.size() > 3) throw new EvokerException("usage: evoker export prism <pack-url> [file.zip] [--full]");
            exportPrism(arg(args, 1, "export prism <pack-url> [file.zip] [--full]"), args.size() > 2 ? args.get(2) : null, full);
            return;
        }
        if (!format.equals("mrpack") && !format.equals("packwiz") || args.size() > 2) {
            throw new EvokerException("usage: evoker " + usage);
        }
        if (full) throw new EvokerException("--full is for export prism");
        String file = args.size() > 1 ? args.get(1) : null;
        Manifest manifest = Manifest.read(dir);
        if (PLUGIN_LOADERS.contains(manifest.game().loader())) {
            throw new EvokerException(format + " packs can't run " + manifest.game().loader()
                    + "; only vanilla, fabric, quilt and neoforge packs can be exported");
        }
        Lock lock = lockForExport();
        Path out = format.equals("mrpack") ? output(file, manifest, ".mrpack")
                : dir.resolve(file != null ? file : "packwiz").toAbsolutePath().normalize();
        if (format.equals("mrpack")) Mrpack.write(http, dir, manifest, lock, out, TEMP);
        else Packwiz.write(dir, manifest, lock, out);
        log("exported " + manifest.name() + " to " + out);
    }

    /**
     * export prism <pack-url> [file.zip] [--full]: a Prism instance players import, with this evoker.jar inside; it
     * installs and updates the pack from url on every launch. full: with the pack's files, so the first launch only
     * downloads what changed since.
     */
    void exportPrism(String url, String file, boolean full) {
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            throw new EvokerException("export prism needs the pack's URL, where players' instances fetch it from (not " + url
                    + "); publish the pack first, or try it with evoker serve");
        }
        Manifest manifest = Manifest.read(dir);
        Lock lock = lockForExport();
        Pack.Source source = Pack.Source.of(url, null);
        if (Http.unencrypted(url)) {
            warn("players' instances fetch the pack from " + url + ", which isn't encrypted (http://): someone on their"
                    + " network could change it, and run code on their computers through it. Publish it at an https://"
                    + " address (for evoker serve: behind an HTTPS reverse proxy, with --url)");
        }
        Path out = output(file != null ? file : manifest.name().replaceAll("[\\\\/:*?\"<>|]", "-") + (full ? "-prism-full.zip" : "-prism.zip"),
                manifest, ".zip");
        TreeMap<String, byte[]> entries = new TreeMap<>(PrismInstance.export(manifest, lock, source,
                Pack.icon(http, Pack.Source.of(null, dir.toString())), jar()));
        writeZip(out, entries, full ? PrismInstance.files(http, dir, manifest, lock) : new TreeMap<>());
        if (!source.isZip()) {
            try {
                if (http.jsonOrNull(source.url() + Manifest.FILE) == null) {
                    warn("there is no pack at " + source.url() + " yet; players' instances install nothing until you publish it");
                }
            } catch (EvokerException e) {
                warn("cannot reach " + source.url() + " (" + e.getMessage() + "); check the URL before sharing the instance");
            }
        }
        if (!SelfUpdate.published(VERSION)) {
            warn("this is a development build of evoker (" + VERSION + "); instances exported from it can't update evoker");
        }
        boolean betas = SelfUpdate.userChannel(VERSION).equals("beta");
        if (SelfUpdate.isBeta(VERSION) || betas) {
            warn((SelfUpdate.isBeta(VERSION) ? "this is a beta of evoker (" + VERSION + "), and players of this instance get it too; " : "")
                    + "the instance's evoker follows " + (betas ? "the beta channel: each newer beta, and releases"
                    + " (to export one that follows releases: evoker config channel release --user)" : "releases"));
        }
        log("exported " + manifest.name() + " to " + out + (full ? " (" + Terminal.amount(out.toFile().length()) + ")" : "")
                + "; players import it in Prism Launcher (Add Instance > Import),"
                + " and every launch installs the pack's newest version from " + source);
    }

    /** migrate: rewrites the pack's evoker.json and evoker.lock in the current format. */
    void migrate() {
        if (!Files.exists(dir.resolve(Manifest.FILE))) throw new EvokerException("no " + Manifest.FILE + " in " + dir + " (migrate runs in a pack folder)");
        String current = "evoker " + DataFixer.SINCE.get(DataFixer.FORMAT) + "'s format (" + DataFixer.FORMAT + ")";
        List<String> upgraded = DataFixer.upgrade(dir);
        if (upgraded.isEmpty()) {
            log("the pack is already in " + current);
            return;
        }
        log("migrated " + String.join(" and ", upgraded) + " to " + current + "; servers and players need evoker "
                + DataFixer.SINCE.get(DataFixer.FORMAT) + " or newer to read the pack once you publish it");
    }

    /**
     * serve [--port] [--url]: hosts this pack folder as a pack URL until the process is stopped. url is the address
     * players reach it at, for prism.zip; null for the one each request came to, over http.
     */
    void serve(String port, String url) {
        if (url != null && !url.startsWith("https://") && !url.startsWith("http://")) {
            throw new EvokerException("--url is the address players reach the pack at, like https://pack.example.com/, not " + url);
        }
        if (url != null && url.endsWith(".zip")) throw new EvokerException("--url is the pack folder's address; serve doesn't serve a zip");
        if (url != null && Http.unencrypted(url)) {
            warn(url + " isn't encrypted (http://): instances from /prism.zip fetch the pack over it, where someone on"
                    + " the players' network could change it. Put the server behind an HTTPS reverse proxy");
        }
        int number;
        try {
            number = Integer.parseInt(port);
        } catch (NumberFormatException e) {
            number = -1;
        }
        if (number < 1 || number > 65535) throw new EvokerException("--port is a number from 1 to 65535, not " + port);
        Manifest manifest = Manifest.read(dir);
        lockForExport();
        Path jar = jar();
        PackServer.start(dir, Files.isRegularFile(jar) && jar.toString().endsWith(".jar") ? jar : null, number,
                url == null ? null : Pack.Source.of(url, null).url());
        String host;
        try {
            host = java.net.InetAddress.getLocalHost().getHostName();
        } catch (java.net.UnknownHostException e) {
            host = "<this computer's address>";
        }
        log("serving " + manifest.name() + " at http://localhost:" + number + "/ (from other computers: "
                + (url != null ? Pack.Source.of(url, null).url() : "http://" + host + ":" + number + "/") + "); Ctrl+C to stop");
        try {
            new java.util.concurrent.CountDownLatch(1).await(); // until Ctrl+C ends the process
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** How many of evoker check's errors zip, export and serve show. */
    private static final int MOST_ERRORS = 5;

    /** The pack's lock, with the override files on disk recorded in it; warns about what evoker check calls errors. */
    private Lock lockForExport() {
        if (!Files.exists(dir.resolve(Lock.FILE))) throw new EvokerException("no " + Lock.FILE + " in " + dir + " (run evoker lock)");
        Lock lock = Lock.read(dir);
        if (lock.game() == null) throw new EvokerException(Lock.FILE + " has no game version (run evoker lock)");
        Map<String, String> overrides = Overrides.scan(dir);
        if (!lock.overrideFiles().equals(overrides)) {
            lock = new Lock(lock.game(), lock.server(), lock.content(), overrides);
            lock.write(dir);
            log("recorded the changed override files in " + Lock.FILE);
        }
        List<Check.Problem> errors = Check.run(dir, null).problems().stream().filter(Check.Problem::error).collect(Collectors.toList());
        errors.stream().limit(MOST_ERRORS).forEach(p -> warn(p.text()));
        if (errors.size() > MOST_ERRORS) warn((errors.size() - MOST_ERRORS) + " more like these; evoker check lists them all");
        return lock;
    }

    /** file, or the pack's name with extension, here; it must end in extension. */
    private Path output(String file, Manifest manifest, String extension) {
        Path out = dir.resolve(file != null ? file : manifest.name().replaceAll("[\\\\/:*?\"<>|]", "-") + extension)
                .toAbsolutePath().normalize();
        if (!out.getFileName().toString().endsWith(extension)) {
            throw new EvokerException("this writes a " + extension + " file, not " + out.getFileName());
        }
        return out;
    }

    static byte[] read(Path file) {
        try {
            return Files.readAllBytes(file);
        } catch (IOException e) {
            throw new EvokerException("cannot read " + file + ": " + e.getMessage(), e);
        }
    }

    /** A zip of entries (name → bytes) in name order, with fixed times: the same entries make the same bytes. */
    static void writeZip(Path zip, java.util.SortedMap<String, byte[]> entries) {
        writeZip(zip, entries, new TreeMap<>());
    }

    /** writeZip, with files (name → file) after the entries, which don't have to fit in memory. */
    static void writeZip(Path zip, java.util.SortedMap<String, byte[]> entries, java.util.SortedMap<String, Path> files) {
        try {
            Files.createDirectories(zip.getParent());
            try (ZipOutputStream out = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(zip)))) {
                zip(out, entries);
                out.setLevel(Deflater.NO_COMPRESSION); // mods and resource packs are zips already
                for (Map.Entry<String, Path> e : files.entrySet()) {
                    out.putNextEntry(zipEntry(e.getKey()));
                    Files.copy(e.getValue(), out);
                }
            }
        } catch (IOException e) {
            Http.deleteQuietly(zip); // half a zip
            throw new EvokerException("cannot write " + zip + ": " + e.getMessage(), e);
        }
    }

    /** writeZip's bytes. */
    static byte[] zip(java.util.SortedMap<String, byte[]> entries) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            zip(out, entries);
        } catch (IOException e) {
            throw new IllegalStateException(e); // in memory
        }
        return bytes.toByteArray();
    }

    private static void zip(ZipOutputStream out, java.util.SortedMap<String, byte[]> entries) throws IOException {
        for (Map.Entry<String, byte[]> e : entries.entrySet()) {
            out.putNextEntry(zipEntry(e.getKey()));
            out.write(e.getValue());
        }
    }

    private static ZipEntry zipEntry(String name) {
        ZipEntry entry = new ZipEntry(name);
        entry.setTime(new GregorianCalendar(2000, Calendar.JANUARY, 1).getTimeInMillis()); // zips hold local time
        return entry;
    }

    /**
     * install <pack> (client) / server install <pack> [--accept-eula]: a Prism instance, or a server here. The pack
     * is an http(s) URL, or else a path: a pack folder, its evoker.json, or a .zip of it.
     */
    void install(List<String> positional, Map<String, String> flags, boolean server) {
        String usage = (server ? "server install" : "install") + " <pack-url | pack-folder | pack.zip>"
                + (server ? " [--accept-eula]" : "");
        if (positional.size() != 1) {
            if (!server && positional.size() == 2 && positional.get(0).equals("server")) {
                throw new EvokerException("to install a server, use: evoker server install " + positional.get(1));
            }
            throw new EvokerException("usage: evoker " + usage);
        }
        String pack = positional.get(0);
        boolean url = pack.startsWith("https://") || pack.startsWith("http://");
        if (pack.endsWith(".mrpack") || Packwiz.is(pack, dir)) {
            throw new EvokerException(pack + " is a modpack, not an evoker pack; make it one with: evoker import " + pack);
        }
        Pack.Source source = Pack.Source.of(url ? pack : null, url ? null : dir.resolve(pack).toString());
        if (url && Http.unencrypted(pack)) {
            warn(pack + " isn't encrypted (http://, not https://): someone on the network between here and there could"
                    + " change the pack, and run code on this computer through it. Ask its author for an https:// address");
        }
        if (server) {
            new ServerFolder(dir, http).install(source, flags.containsKey("--accept-eula"));
        } else {
            if (flags.containsKey("--accept-eula")) throw new EvokerException("--accept-eula is for servers: evoker server install");
            PrismInstance.install(http, source);
        }
    }

    /** config [setting] [value] [--user]: this server's settings in a server folder, the user's otherwise. */
    String config(List<String> positional, boolean user) {
        Config config = !user && Files.isDirectory(dir.resolve(ServerFolder.STATE)) ? Config.server(dir) : Config.user();
        if (positional.isEmpty()) return config.where() + "\n" + config.show();
        String key = positional.get(0);
        if (positional.size() > 2) throw new EvokerException("usage: evoker config [setting] [value] [--user]");
        if (positional.size() == 1) return key + " = " + config.get(key);
        if (positional.get(1).equals("default")) config.unset(key);
        else config.set(key, positional.get(1));
        return key + " = " + config.get(key) + "\n" + config.where();
    }

    /** import <file.mrpack | url | modrinth-slug | packwiz pack.toml or folder>: a modpack becomes a new pack. */
    void importPack(String ref, boolean optionsTxt) {
        boolean prism = importAny(ref, optionsTxt);
        if (optionsTxt && !prism) warn("--options-txt is for Prism instances; there was no options.txt to import");
    }

    /** import, returning whether ref was a Prism instance. */
    private boolean importAny(String ref, boolean optionsTxt) {
        if (Files.exists(dir.resolve(Manifest.FILE))) {
            throw new EvokerException(Manifest.FILE + " already exists in " + dir + "; import starts a new pack");
        }
        if (ref.startsWith("prism:")) {
            importPrism(PrismInstance.named(ref.substring("prism:".length())), optionsTxt);
            return true;
        }
        Path local = localPath(dir, ref);
        if (ref.endsWith(Manifest.FILE) || local != null && Files.exists(local.resolve(Manifest.FILE))) {
            throw new EvokerException(ref + " is already an evoker pack; install it with: evoker install " + ref);
        }
        if (Packwiz.is(ref, dir)) {
            Packwiz packwiz = Packwiz.of(http, ref, dir);
            importPack(packwiz.read(), () -> packwiz.copyOverrides(dir));
            return false;
        }
        if (local != null && PrismInstance.isInstance(local)) {
            importPrism(local, optionsTxt);
            return true;
        }
        if (local != null && Files.isRegularFile(local)) return importPack(local, optionsTxt);
        String url = ref.startsWith("https://") || ref.startsWith("http://") ? ref
                : modrinth.packUrl(ref.startsWith("modrinth:") ? ref.substring("modrinth:".length()) : ref);
        step("downloading " + url);
        Path temp = http.download(url, TEMP, null).file();
        try {
            return importPack(temp, optionsTxt);
        } finally {
            Http.deleteQuietly(temp);
        }
    }

    /**
     * ref as a path in dir, or null when it can't be one: a URL, or a name with a prefix (modrinth:, prism:), which
     * Windows refuses as a path.
     */
    static Path localPath(Path dir, String ref) {
        if (ref.startsWith("https://") || ref.startsWith("http://")) return null;
        try {
            return dir.resolve(ref);
        } catch (java.nio.file.InvalidPathException e) {
            return null;
        }
    }

    /**
     * A .mrpack or a zipped Prism instance, returning whether it was an instance. Every mod, resource pack and
     * shader in the pack becomes an entry, optional (and for mods, the side) taken from the file's env: files
     * Modrinth knows (by hash) as pinned modrinth: entries, the rest as url: entries.
     */
    private boolean importPack(Path zip, boolean optionsTxt) {
        Path instance = PrismInstance.unzip(zip);
        if (instance != null) {
            importPrism(instance, optionsTxt);
            return true;
        }
        importPack(Mrpack.read(zip), () -> Mrpack.extractOverrides(zip, dir));
        return false;
    }

    /**
     * A Prism instance folder as a new pack. An instance Prism made from a Modrinth modpack can import that pack
     * instead, if the user says so (the instance may have changed since).
     */
    private void importPrism(Path instance, boolean optionsTxt) {
        Pack.Source evoker = PrismInstance.evokerSource(instance);
        if (evoker != null) {
            throw new EvokerException("this Prism instance is the evoker pack at " + evoker + "; work on that pack instead"
                    + " (or install it with evoker install " + evoker + ")");
        }
        PrismInstance.ModrinthPack modrinthPack = PrismInstance.modrinthPack(instance);
        if (modrinthPack != null) {
            String question = "This instance is the Modrinth modpack " + modrinthPack.label() + ". Import that pack from"
                    + " Modrinth instead of the instance as it is now (which keeps changes made in Prism)?";
            if (Terminal.console() == null) {
                log("this instance is the Modrinth modpack " + modrinthPack.label() + "; importing the instance as it is"
                        + " (to import the original pack: evoker import modrinth:" + modrinthPack.projectId() + ")");
            } else if (ask(question)) {
                String url = modrinth.packVersionUrl(modrinthPack.versionId(), modrinthPack.label());
                step("downloading " + url);
                Path temp = http.download(url, TEMP, null).file();
                try {
                    importPack(Mrpack.read(temp), () -> Mrpack.extractOverrides(temp, dir));
                } finally {
                    Http.deleteQuietly(temp);
                }
                return;
            }
        }
        importPack(PrismInstance.read(instance, optionsTxt), () -> PrismInstance.copyOverrides(instance, dir, optionsTxt));
    }

    /** A modpack (a .mrpack, or a packwiz pack read into the same shape) as a new pack; copyOverrides writes its configs. */
    private void importPack(Mrpack pack, Runnable copyOverrides) {
        Map<String, JsonNode> byHash = modrinth.versionsByHash(
                pack.files().stream().map(Mrpack.PackFile::sha512).filter(Objects::nonNull).collect(Collectors.toList()));
        Map<String, String> slugs = modrinth.slugs(
                byHash.values().stream().map(v -> v.path("project_id").asText("")).collect(Collectors.toSet()));

        Map<String, Manifest.Content> content = new LinkedHashMap<>();
        List<String> skipped = new ArrayList<>();
        List<String> unsourced = new ArrayList<>();
        for (Mrpack.PackFile f : pack.files()) {
            String folder = f.path().substring(0, Math.max(0, f.path().indexOf('/')));
            String type;
            switch (folder) {
                case "mods":
                    type = "mod";
                    break;
                case "resourcepacks":
                    type = "resourcepack";
                    break;
                case "shaderpacks":
                    type = "shaderpack";
                    break;
                case "plugins":
                    type = "plugin";
                    break;
                default:
                    type = null;
                    break;
            }
            boolean client = !f.client().equals("unsupported"), server = !f.server().equals("unsupported");
            if (type == null || (!client && !server)) {
                skipped.add(f.path());
                continue;
            }
            // Only mods take their side from env; for the other types, the type decides (a shader is never server-side).
            // An unknown env (packwiz's default "both") lets evoker work it out, which url entries can't.
            boolean unknown = f.client().equals("unknown") || f.server().equals("unknown");
            String side = !type.equals("mod") || unknown ? null : client && server ? "both" : client ? "client" : "server";
            Boolean optional = client && f.client().equals("optional");
            JsonNode v = byHash.get(f.sha512());
            if (v == null && f.url() == null) {
                unsourced.add(f.path());
                continue;
            }
            if (v != null) {
                content.put("modrinth:" + slugs.get(v.path("project_id").asText("")),
                        new Manifest.Content(v.path("version_number").asText(""), side, optional, type, null, true));
            } else {
                content.put("url:" + fileName(f.path()), new Manifest.Content(null,
                        side == null && type.equals("mod") ? "both" : side, optional, type, f.url()));
            }
        }
        if (!skipped.isEmpty()) warn("skipping " + skipped.size() + " files evoker doesn't handle: " + skipped);
        if (!unsourced.isEmpty()) {
            warn("skipping " + unsourced.size() + " files that aren't on Modrinth and have no download URL: " + unsourced
                    + "; add them with evoker add url:<name> <url> --type <type>");
        }
        String name = pack.name().trim().isEmpty() ? "Imported pack" : pack.name();
        // The modpack works as it is, so a dependency that can't be resolved doesn't stop the import (a mod for several
        // loaders may "require" one that is only for another). Only entries that lack one stay forced.
        Lock lock = lock(new Manifest(name, "both", pack.game(), content), Lock.empty(), key -> false, false, content.keySet());
        content.replaceAll((key, c) -> resolver.incomplete().contains(key) ? c
                : new Manifest.Content(c.version(), c.side(), c.optional(), c.type(), c.url()));
        Manifest manifest = new Manifest(name, "both", pack.game(), content).withAbout(pack.author(), pack.description());
        copyOverrides.run(); // only now, so that a failed import leaves nothing behind
        lock = new Lock(lock.game(), lock.server(), lock.content(), Overrides.scan(dir));
        manifest.write(dir);
        lock.write(dir);
        long fromModrinth = content.keySet().stream().filter(k -> k.startsWith("modrinth:")).count();
        log("imported " + name + " " + pack.version() + " (" + pack.game().loader() + " " + pack.game().version() + "): "
                + fromModrinth + " from Modrinth, " + (content.size() - fromModrinth) + " from URLs, "
                + pack.overrides() + " override files");
    }

    /** The last path segment without extension, reduced to characters safe in a file name. */
    private static String fileName(String path) {
        String name = path.substring(path.lastIndexOf('/') + 1);
        if (name.contains(".")) name = name.substring(0, name.lastIndexOf('.'));
        name = name.replaceAll("[^A-Za-z0-9._-]", "-");
        if (name.isEmpty()) throw new EvokerException("cannot name " + path);
        return name;
    }

    /**
     * What the pack resolves to. Only goes online for what the lock doesn't already satisfy, or what refresh
     * (content keys) and refreshBuild ask for; a different game version or loader refreshes everything.
     */
    Lock lock(Manifest manifest, Lock before, Predicate<String> refresh, boolean refreshBuild) {
        return lock(manifest, before, refresh, refreshBuild, setOf());
    }

    /** lock, where adding names the entries being added (see Resolver.resolve). */
    Lock lock(Manifest manifest, Lock before, Predicate<String> refresh, boolean refreshBuild, Set<String> adding) {
        Lock.Game have = before.game();
        if (have == null || !have.version().equals(manifest.game().version())
                || !have.loader().equals(manifest.game().loader())) refresh = key -> true;
        Terminal.status("looking up versions...");
        GamePlan game = planGame(manifest, before, refreshBuild);
        Predicate<String> refreshed = refresh;
        Map<String, Lock.Entry> content = planContent(manifest, before.content(), refresh, adding);
        content.replaceAll((key, e) -> hash(key, e, before.content().get(key), refreshed.test(key)));
        return new Lock(game.game(), game.server(), content, Overrides.scan(dir));
    }

    private static final class GamePlan extends Value {
        private final Lock.Game game;
        private final Lock.Server server;

        GamePlan(Lock.Game game, Lock.Server server) {
            this.game = game;
            this.server = server;
        }

        Lock.Game game() {
            return game;
        }

        Lock.Server server() {
            return server;
        }

        @Override
        Object[] values() {
            return new Object[] {game, server};
        }
    }

    /** Whether lock is for another game version, loader, pinned build or side than manifest. */
    static boolean stale(Manifest manifest, Lock lock) {
        Manifest.Game want = manifest.game();
        Lock.Game have = lock.game();
        return have == null || !have.loader().equals(want.loader()) || !have.version().equals(want.version())
                || !want.build().equals("latest") && !want.build().equals(have.build())
                || manifest.sides().contains("server") != (lock.server() != null);
    }

    private GamePlan planGame(Manifest manifest, Lock before, boolean refresh) {
        Manifest.Game want = manifest.game();
        Lock.Game have = before.game();
        boolean serverSide = manifest.sides().contains("server");
        GamePlan keep = new GamePlan(have, before.server());
        boolean sameGame = have != null && have.loader().equals(want.loader()) && have.version().equals(want.version());
        boolean stale = stale(manifest, before);
        boolean gone = refresh && before.server() != null && Server.isGone(before.server().url());
        if (!stale && !gone && !(refresh && want.build().equals("latest"))) return keep;
        Server.Resolved resolved;
        try {
            resolved = server.resolve(want);
        } catch (RateLimitedException e) {
            throw e;
        } catch (EvokerException e) {
            // Same game: keep what is locked and let the user decide. A new game version needs a loader build.
            if (!sameGame) throw e;
            warn(e.getMessage() + "; keeping " + have.loader() + " " + have.version()
                    + (have.build() == null ? "" : " build " + have.build()));
            return keep;
        }
        // Same build means nothing to update, even if a newer installer/launcher exists (rebuilding spigot takes minutes).
        if (!stale && !gone && Objects.equals(resolved.build(), have.build())) return keep;
        return new GamePlan(new Lock.Game(want.version(), want.loader(), resolved.build()),
                serverSide ? new Lock.Server(resolved.url(), Http.hash(resolved.algo(), resolved.hash())) : null);
    }

    private Map<String, Lock.Entry> planContent(Manifest manifest, Map<String, Lock.Entry> locked,
                                                Predicate<String> refresh, Set<String> adding) {
        boolean upToDate = manifest.content().entrySet().stream().allMatch(e -> {
            Lock.Entry have = locked.get(e.getKey());
            return have != null && !refresh.test(e.getKey()) && Resolver.satisfies(have, e.getValue(), manifest);
        });
        if (!upToDate) return resolver.resolve(manifest, locked, refresh, adding);
        return Resolver.finish(Resolver.prune(locked, manifest.content().keySet()), manifest);
    }

    /**
     * Entries without an upstream hash (url entries, some Hangar links) are downloaded once, to a temp file, and
     * locked by their sha256. The locked hash is reused while the URL stays the same; a refreshed url entry
     * accepts whatever the URL serves now.
     */
    private Lock.Entry hash(String key, Lock.Entry e, Lock.Entry old, boolean refreshed) {
        if (e.hash() != null) return e;
        boolean accept = refreshed && Resolver.source(key).equals("url");
        if (old != null && !accept && old.hash() != null && Objects.equals(old.url(), e.url())) {
            return e.withHash(old.hash(), old.sha1());
        }
        step("hashing " + key);
        Http.Fetched fetched = http.download(e.url(), TEMP, null);
        Http.deleteQuietly(fetched.file());
        return e.withHash("sha256:" + fetched.sha256(), e.type().equals("resourcepack") ? fetched.sha1() : null);
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    static final class GameVersion extends Value {
        private final String version;
        private final String build;

        GameVersion(String version, String build) {
            this.version = version;
            this.build = build;
        }

        String version() {
            return version;
        }

        String build() {
            return build;
        }

        @Override
        Object[] values() {
            return new Object[] {version, build};
        }
    }

    /** from is null when nothing was locked. */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    static final class GameChange extends Value {
        private final GameVersion from;
        private final GameVersion to;

        GameChange(GameVersion from, GameVersion to) {
            this.from = from;
            this.to = to;
        }

        GameVersion from() {
            return from;
        }

        GameVersion to() {
            return to;
        }

        @Override
        Object[] values() {
            return new Object[] {from, to};
        }
    }

    /** change is added, removed, updated or kept (a pin upgrade left alone); from / to are versions. */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    static final class Change extends Value {
        private final String key;
        private final String change;
        private final String from;
        private final String to;
        private final Boolean pinned;

        Change(String key, String change, String from, String to, Boolean pinned) {
            this.key = key;
            this.change = change;
            this.from = from;
            this.to = to;
            this.pinned = pinned;
        }

        String key() {
            return key;
        }

        String change() {
            return change;
        }

        String from() {
            return from;
        }

        String to() {
            return to;
        }

        Boolean pinned() {
            return pinned;
        }

        @Override
        Object[] values() {
            return new Object[] {key, change, from, to, pinned};
        }
    }

    /** null when the game version and build didn't change. */
    static GameChange gameChange(Lock before, Lock after) {
        Lock.Game a = before.game(), b = after.game();
        if (b == null || (a != null && a.version().equals(b.version()) && Objects.equals(a.build(), b.build()))) return null;
        return new GameChange(a == null ? null : new GameVersion(a.version(), a.build()),
                new GameVersion(b.version(), b.build()));
    }

    static List<Change> changes(Lock before, Lock after, Manifest manifest, Set<String> kept) {
        Set<String> keys = new TreeSet<>(before.content().keySet());
        keys.addAll(after.content().keySet());
        List<Change> changes = new ArrayList<>();
        for (String key : keys) {
            Lock.Entry x = before.content().get(key), y = after.content().get(key);
            Manifest.Content c = manifest.content().get(key);
            Boolean pinned = c == null || c.url() != null ? null : c.pinned();
            String from = x == null ? null : x.version(), to = y == null ? null : y.version();
            if (kept.contains(key)) changes.add(new Change(key, "kept", from, to, pinned));
            else if (x == null) changes.add(new Change(key, "added", null, to, pinned));
            else if (y == null) changes.add(new Change(key, "removed", from, null, pinned));
            else if (!same(x, y)) changes.add(new Change(key, "updated", from, to, pinned));
        }
        return changes;
    }

    /** Same version; url entries (no version) compare by URL and hash. */
    private static boolean same(Lock.Entry x, Lock.Entry y) {
        if (x.versionId() != null) return x.versionId().equals(y.versionId());
        return Objects.equals(x.url(), y.url()) && Objects.equals(x.hash(), y.hash());
    }

    static void printChanges(Lock before, Lock after, Manifest manifest, Set<String> kept, String output) {
        GameChange game = gameChange(before, after);
        List<Change> changes = changes(before, after, manifest, kept);
        if (output.equals("json")) {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("format", 2);
            json.put("game", game);
            json.put("content", changes);
            Terminal.json(Json.string(json));
            return;
        }
        if (game != null) {
            log(Terminal.bold("game") + "  " + (game.from() == null ? "" : label(game.from()) + " -> ") + label(game.to()));
        }
        int keyWidth = changes.stream().mapToInt(c -> c.key().length()).max().orElse(0);
        for (Change c : changes) {
            // Something the pack asks for itself may be a dependency of something else as well.
            List<String> requiredBy = after.content().containsKey(c.key()) && !manifest.content().containsKey(c.key())
                    ? after.content().get(c.key()).requiredBy() : null;
            String key = String.format("%-" + keyWidth + "s", c.key()), line;
            switch (c.change()) {
                case "added":
                    line = Terminal.green("+ " + key) + "  " + Compat.orElse(c.to(), "")
                            + (requiredBy == null || requiredBy.isEmpty() ? "" : Terminal.dim("  dependency of " + some(requiredBy)));
                    break;
                case "removed":
                    line = Terminal.red("- " + key) + "  " + Compat.orElse(c.from(), "");
                    break;
                case "kept":
                    line = "= " + key + "  " + c.from() + Terminal.dim("  pinned");
                    break;
                default:
                    line = Terminal.cyan("~ " + key) + "  "
                            + (c.from() == null ? "file changed" : Terminal.dim(c.from() + " ->") + " " + c.to());
            }
            log(Compat.stripTrailing(line));
        }
        String counts = Stream.of("added", "updated", "removed")
                .map(what -> changes.stream().filter(c -> c.change().equals(what)).count() + " " + what)
                .filter(count -> !count.startsWith("0 ")).collect(Collectors.joining(", "));
        log(counts.isEmpty() ? "content is up to date" : counts);
    }

    /** The first few of keys, as an API many mods need can have dozens. */
    static String some(List<String> keys) {
        return keys.size() <= 3 ? String.join(", ", keys)
                : String.join(", ", keys.subList(0, 2)) + " and " + (keys.size() - 2) + " more";
    }

    /** The game change and content changes between two locks, one line each, for the update window. */
    static List<String> changeLines(Lock before, Lock after, Manifest manifest) {
        return changeLines(gameChange(before, after), changes(before, after, manifest, setOf()));
    }

    private static List<String> changeLines(GameChange game, List<Change> changes) {
        List<String> lines = new ArrayList<>();
        if (game != null) lines.add("game: " + (game.from() == null ? "" : label(game.from()) + " -> ") + label(game.to()));
        for (Change c : changes) {
            String what;
            switch (c.change()) {
                case "added":
                    what = "added" + (c.to() == null ? "" : " " + c.to());
                    break;
                case "removed":
                    what = "removed";
                    break;
                case "kept":
                    what = "kept " + c.from() + " (pinned)";
                    break;
                default:
                    what = c.from() == null ? "file changed" : c.from() + " -> " + c.to();
            }
            lines.add(c.key() + ": " + what);
        }
        return lines;
    }

    static String label(GameVersion v) {
        return v.version() + (v.build() == null ? "" : " build " + v.build());
    }

    /** One row of evoker list; also its JSON shape. pinned is null for dependencies and URL entries. */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    static final class Listed extends Value {
        private final String key;
        private final String type;
        private final String projectId;
        private final String version;
        private final Boolean pinned;
        private final List<String> sides;
        private final boolean optional;
        private final String group;
        private final List<String> requiredBy;

        Listed(String key, String type, String projectId, String version, Boolean pinned, List<String> sides,
                boolean optional, String group, List<String> requiredBy) {
            this.key = key;
            this.type = type;
            this.projectId = projectId;
            this.version = version;
            this.pinned = pinned;
            this.sides = sides;
            this.optional = optional;
            this.group = group;
            this.requiredBy = requiredBy;
        }

        String key() {
            return key;
        }

        String type() {
            return type;
        }

        String projectId() {
            return projectId;
        }

        String version() {
            return version;
        }

        Boolean pinned() {
            return pinned;
        }

        List<String> sides() {
            return sides;
        }

        boolean optional() {
            return optional;
        }

        String group() {
            return group;
        }

        List<String> requiredBy() {
            return requiredBy;
        }

        @Override
        Object[] values() {
            return new Object[] {key, type, projectId, version, pinned, sides, optional, group, requiredBy};
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    static final class ListedGame extends Value {
        private final String version;
        private final String loader;
        private final String build;
        private final boolean pinned;

        ListedGame(String version, String loader, String build, boolean pinned) {
            this.version = version;
            this.loader = loader;
            this.build = build;
            this.pinned = pinned;
        }

        String version() {
            return version;
        }

        String loader() {
            return loader;
        }

        String build() {
            return build;
        }

        boolean pinned() {
            return pinned;
        }

        @Override
        Object[] values() {
            return new Object[] {version, loader, build, pinned};
        }
    }

    /** list [type] [--output=text|json]: what evoker.json asks for and evoker.lock has, offline. */
    String list(String type, String output) {
        if (type != null) type = Manifest.checkType(type.endsWith("s") ? type.substring(0, type.length() - 1) : type);
        Manifest manifest = Manifest.read(dir);
        Lock lock = Lock.read(dir);
        Manifest.Game g = manifest.game();
        ListedGame game = new ListedGame(g.version(), g.loader(), lock.game() == null ? g.build() : lock.game().build(),
                !g.build().equals("latest"));
        List<Listed> rows = new ArrayList<>();
        Set<String> keys = new TreeSet<>(manifest.content().keySet());
        keys.addAll(lock.content().keySet());
        for (String key : keys) {
            Manifest.Content wanted = manifest.content().get(key);
            Lock.Entry entry = lock.content().get(key);
            Boolean pinned = wanted == null || wanted.url() != null ? null : wanted.pinned();
            Listed row = entry == null
                    ? new Listed(key, wanted.type(), null, wanted.version(), pinned, null, wanted.isOptional(),
                            wanted.group(), listOf())
                    : new Listed(key, entry.type(), entry.projectId(), entry.version(), pinned, entry.sides(),
                            Boolean.TRUE.equals(entry.optional()), entry.group(),
                            entry.requiredBy() == null ? listOf() : entry.requiredBy());
            if (type == null || type.equals(row.type())) rows.add(row);
        }
        if (output.equals("json")) {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("format", 2);
            json.put("game", game);
            json.put("content", rows);
            return Json.string(json);
        }
        StringBuilder out = new StringBuilder(Terminal.bold(manifest.name()) + " (" + manifest.side() + "): " + g.loader() + " " + g.version()
                + (game.build() == null ? "" : " build " + game.build()) + (game.pinned() ? " (pinned)" : "") + "\n");
        if (manifest.author() != null) out.append("by ").append(manifest.author()).append("\n");
        if (manifest.description() != null) out.append(manifest.description()).append("\n");
        int keyWidth = rows.stream().mapToInt(r -> r.key().length()).max().orElse(0);
        int versionWidth = rows.stream().mapToInt(r -> Compat.orElse(r.version(), "-").length()).max().orElse(0);
        Map<String, List<Listed>> groups = new LinkedHashMap<>();
        for (String t : Manifest.TYPES) groups.put(t + "s", new ArrayList<>());
        groups.put("not locked yet", new ArrayList<>());
        for (Listed r : rows) groups.get(r.sides() == null || r.type() == null ? "not locked yet" : r.type() + "s").add(r);
        groups.forEach((group, members) -> {
            if (members.isEmpty()) return;
            out.append("\n").append(Terminal.bold(group)).append(Terminal.dim(" (" + members.size() + ")")).append("\n");
            for (Listed r : members) {
                String sides = r.sides() == null ? "-" : r.sides().size() == 2 ? "both" : r.sides().get(0);
                String status = r.sides() == null ? "run evoker lock"
                        : r.pinned() != null ? (r.pinned() ? "pinned" : "latest")
                        : !r.requiredBy().isEmpty() ? "dependency of " + some(r.requiredBy())
                        : "url";
                String line = String.format("  %-" + keyWidth + "s  %-" + versionWidth + "s  %-6s  %s%s",
                        r.key(), Compat.orElse(r.version(), "-"), sides, status,
                        (r.optional() ? ", optional" : "") + (r.group() == null ? "" : " (" + r.group() + ")"));
                out.append(r.sides() == null ? Terminal.yellow(line) : status.startsWith("dependency") ? Terminal.dim(line) : line).append("\n");
            }
        });
        return Compat.stripTrailing(out.toString());
    }
}
