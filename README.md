# file-guard

[![Tests](https://github.com/Amir786x/file-guard/actions/workflows/tests.yml/badge.svg)](https://github.com/Amir786x/file-guard/actions/workflows/tests.yml)

A Java app that tells you when files in a folder have been changed, added, deleted or moved.

It takes a SHA-256 fingerprint of every file, then compares them later. This is called file integrity monitoring. Security teams use it to spot tampering, and forensic examiners use the same idea to show that evidence has not changed.

![file-guard showing four changes it found in a folder](docs/changes.png)

## Run it

Open the folder in IntelliJ IDEA, let it load the Maven project, then run `Main`. You need Java 17 or newer.

1. Choose a folder.
2. Take a snapshot while you trust what is in it.
3. Come back later and check for changes.

It also works from the command line, using the program arguments `snapshot FOLDER` or `check FOLDER`. The exit code is 0 for no changes, 1 for changes and 2 for a problem.

## How it works

| Class | Job |
|---|---|
| `FolderScanner` | Walks through the folder |
| `Hasher` | Makes the SHA-256 fingerprints |
| `SnapshotStore` | Saves and loads snapshots |
| `SnapshotComparer` | Finds the differences |
| `GuardWindow` | The window, with scanning done in the background |

A changed file is found even if its size and date are the same, because the contents are compared. A file with the same contents under a new name is reported as moved.

## Tests

Run `FileGuardTest` in IntelliJ, or `mvn test`.

## Limits

- It checks when you ask it to. It does not watch files live.
- It shows that a file changed, but not who changed it.
- Snapshots are kept in `.file-guard` in your home folder. Damage is detected, but someone with access to your account could replace both a file and its snapshot. A stronger version would keep snapshots on another computer.
