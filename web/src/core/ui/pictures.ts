/** Makes a photo small enough to send over a slow connection. @returns base64 without the part before the comma */
export async function shrink(file: Blob, most = 1280): Promise<string> {
  const image = await createImageBitmap(file, { imageOrientation: 'from-image' })
  const size = Math.min(1, most / Math.max(image.width, image.height))
  const canvas = Object.assign(document.createElement('canvas'), { width: Math.round(image.width * size), height: Math.round(image.height * size) })
  canvas.getContext('2d')!.drawImage(image, 0, 0, canvas.width, canvas.height)
  image.close()
  return canvas.toDataURL('image/jpeg', 0.7).split(',')[1]!
}
