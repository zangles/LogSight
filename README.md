# LogSight

<img src="art/icon.webp" alt="LogSight icon" width="128">

A Laravel log viewer inside JetBrains IDEs: every log file of `storage/logs` in a tree, the entries of a file in a table, and the selected entry with its context as formatted JSON and its exception as a readable stack trace, with every frame one click away from the code.

Features:

- Log files in a tree, newest first, followed live: new files and new entries show up on their own.
- Entries in a table, with filters by level and time, and search in one file or in all of them.
- Exceptions as a stack trace you can click through, with `vendor` frames folded.
- Context and extra as formatted, highlighted, foldable JSON.
- Monolog's line format (Laravel's default) and its JSON format.
- Empty or delete logs from the tree.

Made for PhpStorm 2026.3 or newer. It only needs the IntelliJ Platform, so it runs in the other JetBrains IDEs too.

## Usage

Open the **LogSight** tool window (bottom). It has three parts: the files on the left, the entries of the selected file in the middle and the selected entry on their right, or below them when the tool window is too narrow for three columns. Drag the dividers to resize them; the sizes are remembered.

## Files

- The tree shows every `.log` file of the project's `storage/logs`, in their subfolders, the most recently changed first, with size and date. Folders without logs are left out.
- **Choose Logs Folder…** (toolbar) reads another folder instead; the choice is kept per project.
- **Collapse All** closes every folder except the one with the file shown.
- **Empty Log** removes every entry of the selected file, or of every log in the selected folder; the files stay, so a process that has them open (a queue worker) keeps writing to them. **Delete Log** (or the Delete key) deletes them. Both ask first, and are in the right-click menu too.

## Live updates

While the tool window is on screen, LogSight looks at the folder every second (only sizes and dates). New files appear in the tree, and when the open file grows only what was added is read. The selected entry stays selected and its detail is not reloaded. With the newest entries first and the list scrolled to the top, new entries come in at the top, as `tail -f` would show them; scrolled further down, the list stays where it is. A file that shrank or was replaced is read again whole.

**Pause Live Updates** (toolbar) stops it; **Refresh** then reads the folder once. Nothing is read while the tool window is hidden.

The folder is polled rather than watched, so logs written from Docker, WSL or a folder excluded from the project are followed too.

## Entries

- Time, level, channel and the first line of the message of every entry. **Newest First** (toolbar) turns the order around.
- Large files are fine: the table only keeps where each entry starts and reads the messages it shows.
- The **level** list shows how many entries each level has; pick one to see only those. A level chosen stays chosen when you open another file.
- The **time** list keeps the entries of the last 15 minutes, hour, 24 hours or 7 days, or of a **Custom Range…**: `2026-12-17`, `2026-12-17 10:30` or `2026-12-17 10:30:15`, either end may be empty, both ends are included (a date alone is the whole day). The last range is kept in the list.

### Time zones

Laravel writes dates in the app's time zone, without saying which, and it does not have to be the machine's (Laravel's default is UTC). For *Last 15 minutes* to mean the last 15 minutes, LogSight compares the date of a file's last entry with the time the file was last changed, which happen together. When they are too far apart to tell (the file was touched later), the machine's time zone is used. Dates with an offset (the JSON format) say it themselves. A custom range compares dates as written, as the Time column shows them.

## Search

- Type in the search field to see the entries of the open file that hold the text, anywhere in them (message, context or stack trace), ignoring case.
- Tick **All files** to search every log file of the folder instead. The results show the file of each entry, the newest first, up to 10,000. Double-click (or Enter) opens a result in its file, with the entry selected.
- The level and time filters apply to the results too.

## The selected entry

- On top: level, time, channel, a link to the entry's line in the log file and **Copy Entry**. Then the message.
- **Exception**: the class, message and location of the exception, then its stack trace, and the same for each previous exception. Click a frame to open the code at that line (double-click also moves the focus to the editor). Runs of two or more frames in `vendor` are folded into one row; click it to unfold them. Paths logged elsewhere (`/var/www/html/app/...` in Docker or on a server) are matched to the project's files by their end.
- **Context** and **Extra**: the JSON, indented, highlighted and foldable. The exception is shortened to its first line there, since it has its own tab.
- **Raw**: the entry as it is in the file.
- Only the tabs with something in them are shown; an entry with an exception opens on it.

## Formats

- **Line** (Monolog's `LineFormatter`, Laravel's default): `[2026-12-17 10:42:01] local.ERROR: message {"context"} {"extra"}`, with messages and stack traces over several lines. Exceptions logged under any context key are found, with their `[previous exception]` chain.
- **JSON** (Monolog's `JsonFormatter`): one JSON object per line, with `message`, `context`, `level_name` (or `level`), `channel`, `datetime` and `extra`. Exceptions come as objects with `class`, `message`, `file` and `trace`.

Both can be in the same file. Lines that are not an entry stay part of the entry before them, and lines before the first entry are an entry of their own, so nothing in the file is hidden.

## Building

Requires JDK 25 (Gradle can provision it, or point `JAVA_HOME` at the IDE's `jbr` folder).

```bash
./gradlew test buildPlugin -PplatformPath="/path/to/your/IDE"
./gradlew runIde -PplatformPath="/path/to/your/IDE"
./gradlew verifyPlugin -PverifyReleases -PplatformPath="/path/to/your/IDE"
```

Without `platformPath` the build downloads PhpStorm `platformVersion` (see `gradle.properties`). The plugin ZIP is written to `build/distributions/`. `-PverifyReleases` checks the plugin against every released PhpStorm since 2026.3 (it downloads them).

`samples/laravel-json.log` has entries in the JSON format to try it with.

## License

MIT
