# Give a module to others, or take one

## Pack it

```powershell
node cli/modulyard.mjs pack-module workshop --version 1.0.0 --about "Repairs from the counter to the invoice." --key ../my-key.pem --to ../packages
```

One file holds the module, its screens and its tests. The key is made the first time. Keep it safe and secret, outside the app: only with it can you give out an update. The command shows what others will be told your module can do.

Your Java package does not matter. The module gets the package of the app it goes into.

## Install one

```powershell
node cli/modulyard.mjs install-module ../packages/workshop-1.0.0.modulyard.gz
```

Nothing is changed yet. You see who made it, by a number to compare with them in another way, and what it can do: answer people who are not signed in, talk to other computers, read or change the tables of other modules, and so on. This is read from its code, not from what the maker says. Add `--apply` to install it.

**It runs inside your app.** Reading the code finds what is written openly, not what somebody hides on purpose. Install only what you trust or have read.

A newer version goes in the same way. It must be signed with the same key. Where you changed a file yourself, both changes are kept, as with an [upgrade](6-change-an-app.md). `remove-module` takes it out again.

A package is refused when it was changed after it was signed, writes outside its own folders, needs a module you do not have, or was made for a newer Modulyard.

## A directory of modules

```powershell
node cli/modulyard.mjs make-directory ../packages
```

This writes `modules.json` beside the packages. Put the folder on any web server, or share it as it is. Others see what is there and what fits their app, and install from it:

```powershell
node cli/modulyard.mjs directory https://example.com/modules
```

```powershell
node cli/modulyard.mjs install-module workshop --at https://example.com/modules
```

## The gallery

[The gallery](https://modulyard.baniamin.com/gallery/) is a directory for everybody. See what is there and what fits your app:

```powershell
node cli/modulyard.mjs directory
```

Most of them are **plans**. A plan says which records, fields and steps a module has. It holds no code, so it cannot do anything hidden. Take one by its name, look at it, and say yes:

```powershell
node cli/modulyard.mjs describe --plan parking
```

To change it first, save `https://modulyard.baniamin.com/gallery/plans/parking.json` as `plan.json`, edit it, and give that file to `--plan`.

**Modules with code** are listed there too. Each lies at its maker, and is only installed when it is exactly the file that the gallery promised:

```powershell
node cli/modulyard.mjs install-module workshop --at https://modulyard.baniamin.com/gallery
```

### Put yours in

For a plan, such as the one from [describe it](2-your-own-module.md#or-describe-it):

```powershell
node cli/modulyard.mjs share plan.json --by yourname --group Services
```

For a module with code, first pack it, and put the package and the code where everybody can read them, such as a release on GitHub:

```powershell
node cli/modulyard.mjs share ../packages/workshop-1.0.0.modulyard.gz --by yourname --group Services --source https://github.com/yourname/workshop --at https://github.com/yourname/workshop/releases/download/1.0.0/workshop-1.0.0.modulyard.gz
```

Both write one small file and say where to paste it on GitHub. That makes a pull request. The tests check the entry by themselves: a plan must work, and a package must be what its entry says. The groups are Office, Services, Places and equipment, Health and care, Teaching and leisure, Making and selling.

What you share is public, under the MIT licence for a plan and under your own for a module. For a newer version, change the entry in the same way.
