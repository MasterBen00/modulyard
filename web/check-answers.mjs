// node check-answers.mjs : compares what the screens expect from the server, and send to it, with what WebAnswersTest wrote down.
// TypeScript cannot see this, as it believes what a screen says about an answer.
import { existsSync, readFileSync, readdirSync } from 'node:fs'
import { dirname, join, relative } from 'node:path'
import { fileURLToPath } from 'node:url'
import { parse } from '@vue/compiler-sfc'
import ts from 'typescript'

const here = dirname(fileURLToPath(import.meta.url)).replaceAll('\\', '/'), file = join(here, '../backend/app/target/answers.json')
if (!existsSync(file)) { console.error('Run WebAnswersTest in the backend first.'); process.exit(1) }
const routes = Object.entries(JSON.parse(readFileSync(file, 'utf8'))).map(([key, one]) => { const [method, path] = key.split(' '); return { method, parts: path.split('/'), ...one } })
// An app can leave out modules, while screens of others still know their addresses.
const known = new Set(routes.map((r) => r.parts.slice(0, r.parts[2] === 'm' ? 4 : 3).join('/')))

const files = readdirSync(`${here}/src`, { recursive: true, withFileTypes: true }).filter((f) => f.isFile() && /\.(vue|ts)$/.test(f.name) && !/\.(test|d)\.ts$/.test(f.name)).map((f) => join(f.parentPath, f.name).replaceAll('\\', '/'))
const scripts = new Map()
for (const f of files.filter((f) => f.endsWith('.vue'))) {
  const { descriptor } = parse(readFileSync(f, 'utf8')), blocks = [descriptor.script, descriptor.scriptSetup].filter(Boolean)
  // The same line numbers as in the file.
  scripts.set(`${f}.ts`, blocks.map((b, i) => '\n'.repeat(i ? 0 : b.loc.start.line - 1) + b.content).join('\n'))
}
const options = { ...ts.parseJsonConfigFileContent(ts.readConfigFile(`${here}/tsconfig.json`, ts.sys.readFile).config, ts.sys, here).options, noEmit: true, skipLibCheck: true }
const host = ts.createCompilerHost(options), read = host.getSourceFile, exists = host.fileExists
host.getSourceFile = (name, version) => (scripts.has(name) ? ts.createSourceFile(name, scripts.get(name), version, true) : read(name, version))
host.fileExists = (name) => scripts.has(name) || exists(name)
const program = ts.createProgram([...files.filter((f) => f.endsWith('.ts')), ...scripts.keys()], options, host), checker = program.getTypeChecker()

/** Every text an expression can be. {} stands for a part that is only known later. */
function texts(node, deep = 0) {
  if (!node || deep > 8) return ['{}']
  const next = (n) => texts(n, deep + 1)
  if (ts.isStringLiteralLike(node)) return [node.text]
  if (ts.isTemplateExpression(node)) return node.templateSpans.reduce((all, s) => all.flatMap((a) => next(s.expression).map((x) => a + x + s.literal.text)).slice(0, 40), [node.head.text])
  if (ts.isBinaryExpression(node) && node.operatorToken.kind === ts.SyntaxKind.PlusToken) return next(node.left).flatMap((a) => next(node.right).map((b) => a + b)).slice(0, 40)
  if (ts.isConditionalExpression(node)) return [...next(node.whenTrue), ...next(node.whenFalse)]
  if (ts.isParenthesizedExpression(node) || ts.isAsExpression(node) || ts.isNonNullExpression(node)) return next(node.expression)
  if (ts.isPropertyAccessExpression(node) && node.name.text === 'value') return next(node.expression)
  if (ts.isCallExpression(node) && node.expression.getText() === 'computed' && ts.isArrowFunction(node.arguments[0])) return next(node.arguments[0].body)
  if (ts.isIdentifier(node)) {
    let symbol = checker.getSymbolAtLocation(node)
    if (symbol && symbol.flags & ts.SymbolFlags.Alias) symbol = checker.getAliasedSymbol(symbol)
    const from = symbol?.valueDeclaration
    if (from && ts.isVariableDeclaration(from) && from.initializer && from.parent.flags & ts.NodeFlags.Const) return next(from.initializer)
  }
  return ['{}']
}
function find(method, text) {
  // What follows directly on a word is a question.
  if (/\{\}\{\}/.test(text)) return null
  const parts = text.replace(/\?.*/s, '').replace(/([^/])\{\}$/, '$1').split('/')
  const fits = routes.filter((r) => r.method === method && r.parts.length === parts.length && r.parts.every((p, i) => p === parts[i] || p.startsWith('{') || parts[i].includes('{}')))
  const exact = (r) => r.parts.filter((p, i) => p === parts[i]).length, best = Math.max(...fits.map(exact))
  return fits.filter((r) => exact(r) === best)
}

const plain = (type) => { const parts = type.isUnion() ? type.types.filter((t) => !(t.flags & (ts.TypeFlags.Null | ts.TypeFlags.Undefined))) : [type]; return parts }
const word = (t) => (t.flags & ts.TypeFlags.StringLike ? 'string' : t.flags & ts.TypeFlags.NumberLike ? 'number' : t.flags & ts.TypeFlags.BooleanLike ? 'boolean' : null)
/** What is different between a type of a screen and a shape of the server. */
function differences(type, shape, sending, path = '', deep = 0) {
  if (shape === 'any' || deep > 6) return []
  const parts = plain(type)
  if (!parts.length || parts.some((t) => t.flags & (ts.TypeFlags.Any | ts.TypeFlags.Unknown | ts.TypeFlags.Never | ts.TypeFlags.TypeParameter))) return []
  const words = new Set(parts.map(word)), at = path || 'the answer'
  if (typeof shape === 'string') return !words.has(shape) && !sending ? [`${at} is a ${shape}, not ${checker.typeToString(type)}`] : []
  if (parts.length > 1 || words.has('string') || words.has('number') || words.has('boolean')) return parts.length > 1 ? [] : [`${at} is not a ${[...words][0]}`]
  const one = parts[0]
  if (Array.isArray(shape)) return checker.isArrayLikeType(one) ? differences(checker.getTypeArguments(one)[0] ?? one, shape[0], sending, `${path}[]`, deep + 1) : [`${at} is a list`]
  if (checker.isArrayLikeType(one)) return [`${at} is not a list`]
  if ('*' in shape) return []
  return one.getProperties().flatMap((p) => {
    const name = `${path}${path && '.'}${p.name}`
    if (!(p.name in shape)) return p.flags & ts.SymbolFlags.Optional ? [] : [`${name} ${sending ? 'is not read' : 'is never there'}`]
    return differences(checker.getTypeOfSymbol(p), shape[p.name], sending, name, deep + 1)
  })
}

const wrong = []; let seen = 0
for (const source of program.getSourceFiles()) {
  if (!source.fileName.startsWith(`${here}/src/`)) continue
  const place = (node) => `${relative(here, source.fileName).replaceAll('\\', '/').replace(/\.vue\.ts$/, '.vue')}:${source.getLineAndCharacterOfPosition(node.getStart()).line + 1}`
  const visit = (node) => {
    ts.forEachChild(node, visit)
    if (!ts.isCallExpression(node) || !ts.isIdentifier(node.expression)) return
    const name = node.expression.text, method = { get: 'GET', useSide: 'GET', post: 'POST', put: 'PUT' }[name]
    if (!method) return
    const address = node.arguments[name === 'useSide' ? 2 : 0], paths = texts(address).filter((t) => t.startsWith('/api/'))
    if (!paths.length) return
    for (const path of new Set(paths)) {
      const found = find(method, path)
      if (!found) continue
      // The demo is only there on a public server where anybody may look around.
      if (!found.length) { if (known.has(path.split('/').slice(0, path.startsWith('/api/m/') ? 4 : 3).join('/')) && !/^\/api\/(records|files)\/|^\/api\/auth\/demo$/.test(path)) wrong.push(`${place(node)} ${method} ${path}: there is no such address`); continue }
      seen++
      if (node.typeArguments?.length) {
        const all = found.map((r) => differences(checker.getTypeFromTypeNode(node.typeArguments[0]), r.answers, false))
        if (all.every((d) => d.length)) wrong.push(...all[0].map((d) => `${place(node)} ${method} ${path}: ${d}`))
      }
      if ((name === 'post' || name === 'put') && node.arguments[1]) {
        const all = found.map((r) => (r.takes ? differences(checker.getTypeAtLocation(node.arguments[1]), r.takes, true) : []))
        if (all.every((d) => d.length)) wrong.push(...all[0].map((d) => `${place(node)} ${method} ${path}: ${d}`))
      }
    }
  }
  visit(source)
}
for (const w of [...new Set(wrong)].sort()) console.log(w)
console.log(`${seen} calls compared, ${new Set(wrong).size} different`)
if (seen < 100) { console.error('Too few calls were found, so this check no longer works.'); process.exit(1) }
process.exit(wrong.length ? 1 : 0)
