# file-guard

[![Tests](https://github.com/Amir786x/file-guard/actions/workflows/tests.yml/badge.svg)](https://github.com/Amir786x/file-guard/actions/workflows/tests.yml)

A Java app that tells you when files in a folder have been changed, added, deleted or moved. It can watch live, warn you about behaviour that looks like ransomware, and write a report.

It takes a SHA-256 fingerprint of every file, then compares them later. This is called file integrity monitoring. Security teams use it to spot tampering, and forensic examiners use the same idea to show that evidence has not changed.

![file-guard showing the changes it found in a folder](docs/changes.png)

## What it does

- **Compares** a folder with a snapshot you took earlier
- **Watches live** and shows each change as it happens
- **Warns about ransomware behaviour:** 20 or more files changed or deleted within 10 seconds
- **Finds disguised files**, such as a program named `invoice.jpg`
- **Finds suspicious dates:** the contents changed, but the file's date did not move forward
- **Seals snapshots** with a password, so nobody can quietly replace one
- **Writes a report** with fingerprints from before and after, plus a list that other tools can check

## Run it

Open the folder in IntelliJ IDEA, let it load the Maven project, then run `Main`. You need Java 17 or newer.

1. Choose a folder.
2. Take a snapshot while you trust what is in it. You can leave files out, and seal it with a password.
3. Check for changes later, or click **Watch live**.

It also works from the command line, using these program arguments:

| Arguments | What happens |
|---|---|
| `snapshot FOLDER "*.tmp, node_modules"` | Takes a snapshot. The list of what to leave out is optional |
| `check FOLDER report.html` | Lists the changes. The report is optional |
| `watch FOLDER` | Lists changes as they happen |

For a sealed snapshot, put the password in the environment variable `FILE_GUARD_PASSWORD`. The exit code is 0 for no changes, 1 for changes and 2 for a problem.

## How it works

| Class | Job |
|---|---|
| `FolderScanner`, `Hasher` | Find the files and fingerprint them, using every processor core |
| `FileType` | Works out what a file really is from its first bytes |
| `SnapshotStore`, `Seal` | Save, load and seal snapshots |
| `SnapshotComparer` | Finds the differences |
| `LiveWatch` | Watches for changes and warns about too many at once |
| `Report` | Writes the report |
| `GuardWindow` | The window |

**Why seal a snapshot?** A plain fingerprint shows damage, but someone who can edit your files could also make a new snapshot. A seal is an HMAC, which cannot be made without the password. If a sealed snapshot is swapped for an unsealed one, file-guard refuses it when you give the password.

## Tests

Run the 21 tests in IntelliJ, or use `mvn test`. The live tests change real files in a temporary folder.

I also ran the disguise check over 157,000 ordinary files on a Linux computer. My first version raised over 1,000 false alarms, so I changed the rule. The current one raises none there.

## Limits

- It shows that a file changed, but not who changed it. Windows can record that if you turn on auditing.
- Some honest actions look suspicious. Restoring an old copy of a file moves its date back, and unzipping an archive can change many files at once.
- Ransomware that works slowly will not trigger the warning, though each change is still listed.
- Live watching reports changes but does not stop them.
- An unsealed snapshot could be replaced by someone with access to your account.
