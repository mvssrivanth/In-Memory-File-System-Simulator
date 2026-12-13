import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * In-Memory File System Simulator (requires Java 17+).
 * Patterns: Composite (FileSystemNode/File/Directory),
 *           Command (one class per shell command).
 * Bonus: rwx permissions, search by name / extension.
 */
public class FileSystemSimulator {
    public static void main(String[] args) {
        new Shell().repl();
    }
}

// ----------------------------------------------------- errors
class FSException extends RuntimeException {
    FSException(String message) { super(message); }
}
class NotFoundException extends FSException {
    NotFoundException(String m) { super(m); }
}
class AlreadyExistsException extends FSException {
    AlreadyExistsException(String m) { super(m); }
}
class NotADirectoryException extends FSException {
    NotADirectoryException(String m) { super(m); }
}
class IsADirectoryException extends FSException {
    IsADirectoryException(String m) { super(m); }
}
class DirNotEmptyException extends FSException {
    DirNotEmptyException(String m) { super(m); }
}
class PermissionDeniedException extends FSException {
    PermissionDeniedException(String m) { super(m); }
}
class InvalidPathException extends FSException {
    InvalidPathException(String m) { super(m); }
}

// ------------------------------------------------ permissions
/** rwx flags, e.g. new Permissions("rw-"). */
class Permissions {
    final boolean r, w, x;

    Permissions(String mode) {
        if (mode.length() != 3
                || !mode.chars().allMatch(c -> "rwx-".indexOf(c) >= 0)) {
            throw new InvalidPathException(
                "invalid mode '" + mode + "' (use e.g. rw-, r-x)");
        }
        this.r = mode.charAt(0) == 'r';
        this.w = mode.charAt(1) == 'w';
        this.x = mode.charAt(2) == 'x';
    }

    boolean allows(char perm) {
        return switch (perm) {
            case 'r' -> r;
            case 'w' -> w;
            case 'x' -> x;
            default -> false;
        };
    }

    @Override
    public String toString() {
        return (r ? "r" : "-") + (w ? "w" : "-") + (x ? "x" : "-");
    }

    Permissions copy() { return new Permissions(toString()); }
}

// --------------------------------------- Composite: the nodes
abstract class FileSystemNode {
    String name;
    Directory parent;
    Permissions permissions;

    FileSystemNode(String name, Directory parent, String mode) {
        this.name = name;
        this.parent = parent;
        this.permissions = new Permissions(mode);
    }

    String path() {
        if (parent == null) return "/";
        Deque<String> parts = new ArrayDeque<>();
        FileSystemNode node = this;
        while (node.parent != null) {
            parts.addFirst(node.name);
            node = node.parent;
        }
        return "/" + String.join("/", parts);
    }

    abstract long size();
    abstract boolean isDir();
    abstract FileSystemNode cloneNode();

    /** Stream this node and all its descendants. */
    abstract Stream<FileSystemNode> walk();

    void require(char perm) {
        if (!permissions.allows(perm)) {
            throw new PermissionDeniedException(
                "permission denied: '" + path() + "' lacks '" + perm + "'");
        }
    }
}

class File extends FileSystemNode {
    String content;

    File(String name) { this(name, null, "", "rw-"); }

    File(String name, Directory parent, String content, String mode) {
        super(name, parent, mode);
        this.content = content;
    }

    @Override long size() { return content.length(); }

    @Override boolean isDir() { return false; }

    @Override File cloneNode() {
        return new File(name, null, content, permissions.toString());
    }

    @Override Stream<FileSystemNode> walk() { return Stream.of(this); }
}

class Directory extends FileSystemNode {
    final Map<String, FileSystemNode> children = new LinkedHashMap<>();

    Directory(String name) { this(name, null, "rwx"); }

    Directory(String name, Directory parent, String mode) {
        super(name, parent, mode);
    }

    @Override long size() {            // recursion over the tree
        return children.values().stream()
                       .mapToLong(FileSystemNode::size).sum();
    }

    @Override boolean isDir() { return true; }

    void add(FileSystemNode node) {
        if (children.containsKey(node.name)) {
            throw new AlreadyExistsException(
                "'" + node.name + "' already exists in '" + path() + "'");
        }
        node.parent = this;
        children.put(node.name, node);
    }

    FileSystemNode remove(String name) {
        FileSystemNode node = children.remove(name);
        node.parent = null;
        return node;
    }

    @Override Directory cloneNode() {  // deep copy, recursive
        Directory d = new Directory(name, null, permissions.toString());
        for (FileSystemNode child : children.values()) {
            d.add(child.cloneNode());
        }
        return d;
    }

    @Override Stream<FileSystemNode> walk() {
        return Stream.concat(
            Stream.of(this),
            children.values().stream().flatMap(FileSystemNode::walk));
    }
}

// -------------------------------------------- the file system
/** A (directory, name) pair used by mv/cp/touch. */
record Target(Directory dir, String name) {}

class FileSystem {
    final Directory root = new Directory("");
    Directory cwd = root;

    // ---- path resolution (absolute + relative, '.', '..')
    FileSystemNode resolve(String path) {
        if (path.isEmpty()) throw new InvalidPathException("empty path");
        FileSystemNode node = path.startsWith("/") ? root : cwd;
        for (String part : path.split("/")) {
            if (part.isEmpty() || part.equals(".")) continue;
            if (part.equals("..")) {
                if (node.parent != null) node = node.parent;
                continue;
            }
            if (!node.isDir()) {
                throw new NotADirectoryException(
                    "'" + node.path() + "' is not a directory");
            }
            node.require('x');
            Directory dir = (Directory) node;
            FileSystemNode next = dir.children.get(part);
            if (next == null) {
                throw new NotFoundException(
                    "no such file or directory: '" + path + "'");
            }
            node = next;
        }
        return node;
    }

    /** Return (parent directory, final name) for a path
     *  that may not exist yet. */
    Target resolveParent(String path) {
        if (!path.equals("/")) {
            int end = path.length();
            while (end > 0 && path.charAt(end - 1) == '/') end--;
            path = path.substring(0, end);
        }
        if (path.isEmpty() || path.equals("/")) {
            throw new InvalidPathException("cannot operate on root");
        }
        int idx = path.lastIndexOf('/');
        String head = idx >= 0 ? path.substring(0, idx) : "";
        String name = idx >= 0 ? path.substring(idx + 1) : path;
        if (name.equals(".") || name.equals("..")) {
            throw new InvalidPathException("invalid name '" + name + "'");
        }
        String start = !head.isEmpty() ? head
                     : (path.startsWith("/") ? "/" : ".");
        FileSystemNode parent = resolve(start);
        if (!parent.isDir()) {
            throw new NotADirectoryException(
                "'" + parent.path() + "' is not a directory");
        }
        return new Target((Directory) parent, name);
    }

    private Directory dir(String path) {
        FileSystemNode node = resolve(path);
        if (!node.isDir()) {
            throw new NotADirectoryException(
                "'" + node.path() + "' is not a directory");
        }
        return (Directory) node;
    }

    // ---- operations
    void mkdir(String path, boolean parents) {
        if (parents) {
            Directory node = path.startsWith("/") ? root : cwd;
            for (String part : path.split("/")) {
                if (part.isEmpty() || part.equals(".")) continue;
                if (part.equals("..")) {
                    if (node.parent != null) node = node.parent;
                    continue;
                }
                FileSystemNode child = node.children.get(part);
                if (child != null) {
                    if (!child.isDir()) {
                        throw new NotADirectoryException(
                            "'" + child.path() + "' is not a directory");
                    }
                    node = (Directory) child;
                } else {
                    node.require('w');
                    Directory d = new Directory(part);
                    node.add(d);
                    node = d;
                }
            }
            return;
        }
        Target t = resolveParent(path);
        t.dir().require('w');
        t.dir().add(new Directory(t.name()));
    }

    void touch(String path) {
        try {
            resolve(path);             // exists: nothing to do
            return;
        } catch (NotFoundException e) {
            // fall through and create it
        }
        Target t = resolveParent(path);
        t.dir().require('w');
        t.dir().add(new File(t.name()));
    }

    void write(String path, String text, boolean append) {
        touch(path);
        FileSystemNode node = resolve(path);
        if (node.isDir()) {
            throw new IsADirectoryException(
                "'" + node.path() + "' is a directory");
        }
        node.require('w');
        File f = (File) node;
        f.content = append ? f.content + text : text;
    }

    String cat(String path) {
        FileSystemNode node = resolve(path);
        if (node.isDir()) {
            throw new IsADirectoryException(
                "'" + node.path() + "' is a directory");
        }
        node.require('r');
        return ((File) node).content;
    }

    List<FileSystemNode> ls(String path) {
        FileSystemNode node = resolve(path);
        if (!node.isDir()) return List.of(node);
        node.require('r');
        List<FileSystemNode> list =
            new ArrayList<>(((Directory) node).children.values());
        list.sort((a, b) -> a.name.compareTo(b.name));
        return list;
    }

    void cd(String path) {
        Directory node = dir(path);
        node.require('x');
        cwd = node;
    }

    void rm(String path, boolean recursive) {
        FileSystemNode node = resolve(path);
        if (node == root) throw new InvalidPathException("cannot remove root");
        if (node.isDir() && !((Directory) node).children.isEmpty()
                && !recursive) {
            throw new DirNotEmptyException(
                "'" + node.path() + "' is not empty (use -r)");
        }
        node.parent.require('w');
        if (contains(node, cwd)) {     // keep cwd valid
            cwd = node.parent;
        }
        node.parent.remove(node.name);
    }

    static boolean contains(FileSystemNode ancestor, FileSystemNode node) {
        while (node != null) {
            if (node == ancestor) return true;
            node = node.parent;
        }
        return false;
    }

    /** If dst is an existing directory, place src inside it;
     *  otherwise treat dst as the new name. */
    private Target target(FileSystemNode src, String dstPath) {
        try {
            FileSystemNode dst = resolve(dstPath);
            if (dst.isDir()) return new Target((Directory) dst, src.name);
            throw new AlreadyExistsException(
                "'" + dst.path() + "' already exists");
        } catch (NotFoundException e) {
            return resolveParent(dstPath);
        }
    }

    void mv(String srcPath, String dstPath) {
        FileSystemNode src = resolve(srcPath);
        if (src == root) throw new InvalidPathException("cannot move root");
        Target t = target(src, dstPath);
        if (src.isDir() && contains(src, t.dir())) {
            throw new InvalidPathException(
                "cannot move a directory into itself");
        }
        t.dir().require('w');
        src.parent.require('w');
        if (t.dir().children.containsKey(t.name())) {
            throw new AlreadyExistsException(
                "'" + t.name() + "' already exists in '"
                + t.dir().path() + "'");
        }
        src.parent.remove(src.name);
        src.name = t.name();
        t.dir().add(src);
    }

    void cp(String srcPath, String dstPath, boolean recursive) {
        FileSystemNode src = resolve(srcPath);
        if (src.isDir() && !recursive) {
            throw new IsADirectoryException(
                "'" + src.path() + "' is a directory (use -r)");
        }
        src.require('r');
        Target t = target(src, dstPath);
        if (src.isDir() && contains(src, t.dir())) {
            throw new InvalidPathException(
                "cannot copy a directory into itself");
        }
        t.dir().require('w');
        FileSystemNode copy = src.cloneNode();
        copy.name = t.name();
        t.dir().add(copy);
    }

    void chmod(String mode, String path) {
        resolve(path).permissions = new Permissions(mode);
    }

    // ---- bonus: search
    /** Match a glob ("notes*") or extension (".txt"). */
    List<String> find(String pattern, String start) {
        if (pattern.startsWith(".") && !pattern.contains("*")) {
            pattern = "*" + pattern;
        }
        Pattern regex = globToRegex(pattern);
        FileSystemNode base = resolve(start);
        return base.walk()
                   .filter(n -> n != base
                             && regex.matcher(n.name).matches())
                   .map(FileSystemNode::path)
                   .sorted()
                   .collect(Collectors.toList());
    }

    /** Minimal fnmatch: supports *, ? and [set]. */
    private static Pattern globToRegex(String glob) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            if (c == '*') {
                sb.append(".*");
            } else if (c == '?') {
                sb.append('.');
            } else if (c == '[' && glob.indexOf(']', i + 2) > 0) {
                int end = glob.indexOf(']', i + 2);
                String set = glob.substring(i + 1, end);
                if (set.startsWith("!")) set = "^" + set.substring(1);
                sb.append('[').append(set).append(']');
                i = end;
            } else {
                sb.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return Pattern.compile(sb.toString());
    }

    String tree(String path) {
        List<String> lines = new ArrayList<>();
        FileSystemNode node = resolve(path);
        lines.add(node.name.isEmpty() ? "/" : node.name);
        if (node.isDir()) treeRec((Directory) node, "", lines);
        return String.join("\n", lines);
    }

    private void treeRec(Directory node, String prefix, List<String> lines) {
        List<FileSystemNode> kids = new ArrayList<>(node.children.values());
        kids.sort((a, b) -> a.name.compareTo(b.name));
        for (int i = 0; i < kids.size(); i++) {
            FileSystemNode k = kids.get(i);
            boolean last = i == kids.size() - 1;
            String branch = last ? "└── " : "├── ";
            String suffix = k.isDir() ? "/" : "";
            lines.add(prefix + branch + k.name + suffix);
            if (k.isDir()) {
                String pad = last ? "    " : "│   ";
                treeRec((Directory) k, prefix + pad, lines);
            }
        }
    }
}

// -------------------------------------------- Command pattern
abstract class Command {
    final String name;
    final String usage;

    Command(String name, String usage) {
        this.name = name;
        this.usage = usage;
    }

    abstract String execute(FileSystem fs, List<String> args);

    void need(List<String> args, int n) {
        if (args.size() < n) throw new FSException("usage: " + usage);
    }

    record Flags(Set<String> flags, List<String> rest) {}

    static Flags splitFlags(List<String> args) {
        Set<String> flags = new LinkedHashSet<>();
        for (String a : args) {
            if (a.startsWith("-") && a.length() > 1) flags.add(a);
        }
        List<String> rest = new ArrayList<>();
        for (String a : args) {
            if (!flags.contains(a)) rest.add(a);
        }
        return new Flags(flags, rest);
    }
}

class MkdirCmd extends Command {
    MkdirCmd() { super("mkdir", "mkdir [-p] <dir>..."); }
    @Override String execute(FileSystem fs, List<String> args) {
        Flags f = splitFlags(args);
        need(f.rest(), 1);
        for (String p : f.rest()) {
            fs.mkdir(p, f.flags().contains("-p"));
        }
        return "";
    }
}

class LsCmd extends Command {
    LsCmd() { super("ls", "ls [-l] [path]"); }
    @Override String execute(FileSystem fs, List<String> args) {
        Flags f = splitFlags(args);
        List<FileSystemNode> nodes =
            fs.ls(f.rest().isEmpty() ? "." : f.rest().get(0));
        if (f.flags().contains("-l")) {
            return nodes.stream()
                .map(n -> String.format("%s%s %6d %s%s",
                    n.isDir() ? "d" : "-", n.permissions, n.size(),
                    n.name, n.isDir() ? "/" : ""))
                .collect(Collectors.joining("\n"));
        }
        return nodes.stream()
            .map(n -> n.name + (n.isDir() ? "/" : ""))
            .collect(Collectors.joining("  "));
    }
}

class CdCmd extends Command {
    CdCmd() { super("cd", "cd <path>"); }
    @Override String execute(FileSystem fs, List<String> args) {
        fs.cd(args.isEmpty() ? "/" : args.get(0));
        return "";
    }
}

class PwdCmd extends Command {
    PwdCmd() { super("pwd", "pwd"); }
    @Override String execute(FileSystem fs, List<String> args) {
        return fs.cwd.path();
    }
}

class TouchCmd extends Command {
    TouchCmd() { super("touch", "touch <file>..."); }
    @Override String execute(FileSystem fs, List<String> args) {
        need(args, 1);
        for (String p : args) fs.touch(p);
        return "";
    }
}

class CatCmd extends Command {
    CatCmd() { super("cat", "cat <file>"); }
    @Override String execute(FileSystem fs, List<String> args) {
        need(args, 1);
        return fs.cat(args.get(0));
    }
}

class WriteCmd extends Command {
    WriteCmd() { super("write", "write [-a] <file> <text>"); }
    @Override String execute(FileSystem fs, List<String> args) {
        Flags f = splitFlags(args);
        need(f.rest(), 2);
        fs.write(f.rest().get(0),
                 String.join(" ", f.rest().subList(1, f.rest().size())),
                 f.flags().contains("-a"));
        return "";
    }
}

class RmCmd extends Command {
    RmCmd() { super("rm", "rm [-r] <path>..."); }
    @Override String execute(FileSystem fs, List<String> args) {
        Flags f = splitFlags(args);
        need(f.rest(), 1);
        for (String p : f.rest()) {
            fs.rm(p, f.flags().contains("-r"));
        }
        return "";
    }
}

class MvCmd extends Command {
    MvCmd() { super("mv", "mv <src> <dst>"); }
    @Override String execute(FileSystem fs, List<String> args) {
        need(args, 2);
        fs.mv(args.get(0), args.get(1));
        return "";
    }
}

class CpCmd extends Command {
    CpCmd() { super("cp", "cp [-r] <src> <dst>"); }
    @Override String execute(FileSystem fs, List<String> args) {
        Flags f = splitFlags(args);
        need(f.rest(), 2);
        fs.cp(f.rest().get(0), f.rest().get(1), f.flags().contains("-r"));
        return "";
    }
}

class DuCmd extends Command {
    DuCmd() { super("du", "du [path]"); }
    @Override String execute(FileSystem fs, List<String> args) {
        FileSystemNode n = fs.resolve(args.isEmpty() ? "." : args.get(0));
        return n.size() + "\t" + n.path();
    }
}

class ChmodCmd extends Command {
    ChmodCmd() { super("chmod", "chmod <rwx-mode> <path>"); }
    @Override String execute(FileSystem fs, List<String> args) {
        need(args, 2);
        fs.chmod(args.get(0), args.get(1));
        return "";
    }
}

class FindCmd extends Command {
    FindCmd() { super("find", "find <name|*.ext> [start]"); }
    @Override String execute(FileSystem fs, List<String> args) {
        need(args, 1);
        String start = args.size() > 1 ? args.get(1) : ".";
        return String.join("\n", fs.find(args.get(0), start));
    }
}

class TreeCmd extends Command {
    TreeCmd() { super("tree", "tree [path]"); }
    @Override String execute(FileSystem fs, List<String> args) {
        return fs.tree(args.isEmpty() ? "." : args.get(0));
    }
}

/** Invoker: parses a line, looks up the Command, runs it,
 *  reports errors. */
class Shell {
    final FileSystem fs;
    final Map<String, Command> commands = new LinkedHashMap<>();

    Shell() { this(new FileSystem()); }

    Shell(FileSystem fs) {
        this.fs = fs;
        for (Command c : List.of(
                new MkdirCmd(), new LsCmd(), new CdCmd(), new PwdCmd(),
                new TouchCmd(), new CatCmd(), new WriteCmd(), new RmCmd(),
                new MvCmd(), new CpCmd(), new DuCmd(), new ChmodCmd(),
                new FindCmd(), new TreeCmd())) {
            commands.put(c.name, c);
        }
    }

    /** Shell-like tokenizer: whitespace, 'single', "double", \escape. */
    static List<String> split(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inToken = false;
        char quote = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                } else if (quote == '"' && c == '\\' && i + 1 < line.length()
                        && (line.charAt(i + 1) == '"'
                            || line.charAt(i + 1) == '\\')) {
                    cur.append(line.charAt(++i));
                } else {
                    cur.append(c);
                }
            } else if (Character.isWhitespace(c)) {
                if (inToken) {
                    out.add(cur.toString());
                    cur.setLength(0);
                    inToken = false;
                }
            } else if (c == '\'' || c == '"') {
                quote = c;
                inToken = true;
            } else if (c == '\\') {
                if (i + 1 >= line.length()) {
                    throw new IllegalArgumentException(
                        "No escaped character");
                }
                cur.append(line.charAt(++i));
                inToken = true;
            } else {
                cur.append(c);
                inToken = true;
            }
        }
        if (quote != 0) {
            throw new IllegalArgumentException("No closing quotation");
        }
        if (inToken) out.add(cur.toString());
        return out;
    }

    String run(String line) {
        List<String> parts;
        try {
            parts = split(line);
        } catch (IllegalArgumentException e) {
            return "error: " + e.getMessage();
        }
        if (parts.isEmpty()) return "";
        Command cmd = commands.get(parts.get(0));
        if (cmd == null) {
            return "error: unknown command '" + parts.get(0) + "'";
        }
        try {
            return cmd.execute(fs, parts.subList(1, parts.size()));
        } catch (FSException e) {
            return "error: " + e.getMessage();
        }
    }

    void repl() {
        System.out.println("In-memory FS. Commands: "
            + String.join(", ", commands.keySet())
            + " | 'exit' to quit");
        BufferedReader in =
            new BufferedReader(new InputStreamReader(System.in));
        while (true) {
            System.out.print(fs.cwd.path() + " $ ");
            System.out.flush();
            String line;
            try {
                line = in.readLine();
            } catch (IOException e) {
                break;
            }
            if (line == null) break;           // EOF
            if (line.trim().equals("exit")) break;
            String out = run(line);
            if (!out.isEmpty()) System.out.println(out);
        }
    }
}