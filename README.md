# In-Memory-File-System-Simulator
# In-Memory File System Simulator

A command-line simulator of basic operating-system file operations. The file system lives entirely in memory (RAM), so everything is cleared when the program exits.

Built as a Java project for the Problem 25 assignment (IARE, Batch-25).

## Features

- Directories and files in a tree, starting from the root `/`
- Absolute and relative paths, including `.` and `..`
- Permissions in `rwx` form, checked on every operation
- Search by name or glob pattern (`*`, `?`, `[set]`)
- A shell with a command prompt, quoted arguments and escapes

## Requirements

- Java 17 or later

## Getting Started

```
javac FileSystemSimulator.java
java FileSystemSimulator
```

Type `exit` to quit.

## Commands

| Command | Usage | Description |
|---|---|---|
| `mkdir` | `mkdir [-p] <dir>...` | Create directories (`-p` creates parents as needed) |
| `ls` | `ls [-l] [path]` | List directory contents (`-l` shows permissions and sizes) |
| `cd` | `cd <path>` | Change directory |
| `pwd` | `pwd` | Print the current directory |
| `touch` | `touch <file>...` | Create empty files |
| `cat` | `cat <file>` | Print file contents |
| `write` | `write [-a] <file> <text>` | Write text to a file (`-a` appends) |
| `rm` | `rm [-r] <path>...` | Remove files or directories (`-r` removes directories recursively) |
| `mv` | `mv <src> <dst>` | Move or rename |
| `cp` | `cp [-r] <src> <dst>` | Copy files or directories (`-r` for directories) |
| `du` | `du [path]` | Show the size of a file or directory tree |
| `chmod` | `chmod <rwx-mode> <path>` | Change permissions, for example `chmod rw- notes.txt` |
| `find` | `find <name\|*.ext> [start]` | Search for names matching a pattern |
| `tree` | `tree [path]` | Show the directory tree |

## Example Session

```
/ $ mkdir school
/ $ cd school
/school $ touch notes.txt
/school $ write notes.txt Hello!
/school $ cat notes.txt
Hello!
/school $ ls
notes.txt
/school $ pwd
/school
/school $ cd ..
/ $ rm -r school
```

## Design

The project uses two design patterns:

- **Composite:** `FileSystemNode` is the base class, with `File` (leaf) and `Directory` (holds children) as subclasses. Size and traversal work the same way for both.
- **Command:** each shell command is its own class (`MkdirCmd`, `LsCmd`, `CdCmd`, and so on) that extends `Command`. The `Shell` class parses each line and runs the matching command.

Errors are reported as `FSException` subclasses, such as `NotFoundException`, `PermissionDeniedException` and `DirNotEmptyException`, and printed as `error: ...` in the shell.

## Project Structure

```
FileSystemSimulator.java   All classes in one file
README.md                  This file
```

## Team

- M.v.s. Srivanth (26951A04B9)
- Veera Jay Gana Adithya (26951A04B5)

Electronics and Communication Engineering-B, Batch-25
