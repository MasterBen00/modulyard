# Change an app you already have

Your app remembers how each of its files was made, in `.modulyard/base.gz`. Keep that folder in git. So the commands below can tell your own changes from ours, and keep yours.

You need the folder of Modulyard next to your app, and git. Every command first only shows what would change. Add `--apply` to do it. With changes that are not in git yet it refuses, so you can always go back.

## Add a module

```powershell
node cli/modulyard.mjs add-module rental --from ../modulyard
```

What the module needs comes with it. If your copy of Modulyard is newer than your app, upgrade first.

## Take a module out

```powershell
node cli/modulyard.mjs remove-module rental
```

It shows how many rows the module keeps in the database of this computer. They stay there, unused, and are back when you add the module again. With `--drop-data` they are deleted for good at the next start, in every database of this app. Make a backup first.

A module that others need cannot go before them. If your own modules use it, their tests or the build will tell you.

## Upgrade

```powershell
node cli/modulyard.mjs upgrade --from ../modulyard
```

| What it says | What to do |
|---|---|
| You changed these too. Both changes are kept | Nothing |
| You and the new version changed the same place | Open the file, look for `<<<<<<<`, and choose |
| These stay as you made them | Compare them yourself. You deleted the file, or it is a picture, or you have one of the same name |

Your own modules are never touched. A database step that already ran is never changed: if a version of Modulyard did that, the command refuses it.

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
