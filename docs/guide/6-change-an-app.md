# Change an app you already have

Your app remembers how each of its files was made, in `.modulyard/base.gz`. Keep that folder in git. So the commands below can tell your own changes from ours, and keep yours.

You need git, and an internet connection: the commands download the version of Modulyard they need, and remove it afterwards. Every command first only shows what would change. Add `--apply` to do it. With changes that are not in git yet it refuses, so you can always go back.

## Add a module

```powershell
node cli/modulyard.mjs add-module rental
```

What the module needs comes with it. You get the version your app was made from. If it says that the versions differ, upgrade first.

## Take a module out

```powershell
node cli/modulyard.mjs remove-module rental
```

It shows how many rows the module keeps in the database of this computer. They stay there, unused, and are back when you add the module again. With `--drop-data` they are deleted for good at the next start, in every database of this app. Make a backup first.

A module that others need cannot go before them. If your own modules use it, their tests or the build will tell you.

## Get the latest version

Modulyard gets better after you made your app. Your app stays as it is until you bring the changes in. Run these in the folder of your app, one after the other.

**1. Put your work in git.** So you can always go back. If your app is not in git yet, run `git init` first.

```powershell
git add -A
```

```powershell
git commit -m "Before the update"
```

**2. Make a backup of your data.** The app must be running.

```powershell
node dev.mjs backup
```

**3. See what is new.** This downloads the newest version and shows what would change. Nothing is changed yet.

```powershell
node cli/modulyard.mjs upgrade
```

**4. Bring it in.**

```powershell
node cli/modulyard.mjs upgrade --apply
```

**5. Build and start.** The database is brought up to date by itself, and your data stays.

```powershell
node dev.mjs full
```

Look around in the app. When all is well, commit again. If it is not, `git reset --hard` brings your files back to step 1, and `git clean -fd` removes files the update added. A database that was already brought up to date does not go back with them, so put the backup of step 2 back with `node dev.mjs restore <folder> --yes`. That replaces all data you have now.

What it may say in step 3:

| What it says | What to do |
|---|---|
| You changed these too. Both changes are kept | Nothing |
| You and the new version changed the same place | Open the file, look for `<<<<<<<`, and choose |
| These stay as you made them | Compare them yourself. You deleted the file, or it is a picture, or you have one of the same name |

Your own modules are never touched. A database step that already ran is never changed: if a version of Modulyard did that, the command refuses it.

## With a copy of Modulyard on your computer

Add `--from ../modulyard` to `add-module` or `upgrade` to use that folder instead of a download. This is for people who change Modulyard itself, or work without internet.

## Afterwards

```powershell
node dev.mjs types
```

```powershell
node dev.mjs test
```

```powershell
node dev.mjs full
```

An app that was made from another app has no such memory, so it cannot do this.
