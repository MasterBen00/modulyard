#!/usr/bin/env node
// npx create-modulyard my-shop --kit retail
// Gets Modulyard from GitHub, lets it make the app, and removes the download again.
import { spawn } from 'node:child_process'
import { mkdtempSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

const HELP = `Makes a business app of your own.

  npx create-modulyard@latest                                   asks what you want
  npx create-modulyard@latest my-shop --kit retail              a ready kit
  npx create-modulyard@latest my-crm --modules crm              only the modules you name
  npx create-modulyard@latest my-business --all                 every module
  npx create-modulyard@latest kits                              shows the kits

No sample companies: add --empty
More choices: --name "My Shop"  --country GB  --package com.example.shop  --brand "#0b6cff"
Guide: https://modulyard.baniamin.com/how-it-works/`

const args = process.argv.slice(2)
if (args.includes('--help') || args.includes('-h')) console.log(HELP)
else if (Number(process.versions.node.split('.')[0]) < 24) {
  console.error(`This needs Node 24 or newer, and you have ${process.versions.node}. Get it from https://nodejs.org`)
  process.exitCode = 1
} else {
  const { download } = await import('./download.mjs')
  const folder = mkdtempSync(join(tmpdir(), 'create-modulyard-'))
  try {
    console.log('Getting Modulyard ...')
    await download(folder)
    process.exitCode = await new Promise((done, fail) => {
      spawn(process.execPath, [join(folder, 'cli', 'modulyard.mjs'), ...(args[0] === 'kits' ? args : ['new', ...args])], { stdio: 'inherit' }).on('error', fail).on('exit', (code) => done(code ?? 1))
    })
  } catch (error) {
    console.error(error.message)
    process.exitCode = 1
  } finally {
    rmSync(folder, { recursive: true, force: true, maxRetries: 5, retryDelay: 200 })
  }
}
