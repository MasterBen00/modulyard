// Gets the images that Docker needs, and tries again when the line breaks. Docker itself stops at the first hiccup.

/**
 * Which images are not on this computer yet.
 * @param services the services of `docker compose config --format json`
 * @param dockerfile gives the text of the Dockerfile in a folder  @param has tells if an image is here
 */
export function missingImages(services, dockerfile, has, slug) {
  const ready = [], base = []
  for (const [name, { image, build }] of Object.entries(services)) {
    if (!build) { ready.push(image); continue }
    // What it is built on is only needed before the first time. Later Docker keeps it with what it built.
    if (has(image ?? `${slug}-${name}`)) continue
    const stages = new Set()
    for (const [, from, , as] of dockerfile(build.context, build.dockerfile ?? 'Dockerfile').matchAll(/^FROM\s+(?:--\S+\s+)*(\S+)(\s+AS\s+(\S+))?/gim)) {
      if (!stages.has(from) && !from.includes('$')) base.push(from)
      if (as) stages.add(as)
    }
  }
  return [...new Set([...ready, ...base])].filter((image) => !has(image))
}

/** @param pull gets one image, and fails when it cannot  @param pauses how long to wait before each new try, in milliseconds */
export async function getImages(images, pull, { pauses = [5_000, 15_000, 30_000], say = console.log } = {}) {
  for (const [i, image] of images.entries()) {
    say(`Getting ${image} (${i + 1} of ${images.length})`)
    for (let turn = 0; ; turn++) {
      try { await pull(image); break } catch {
        // Docker tells it in full when it starts the app. It may also have it somewhere that we do not see.
        if (turn === pauses.length) return false
        say(`That did not work. Trying again in ${pauses[turn] / 1000} seconds. What is here already is kept.`)
        await new Promise((done) => setTimeout(done, pauses[turn]))
      }
    }
  }
  return true
}
