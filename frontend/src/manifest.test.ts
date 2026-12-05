/// <reference types="node" />
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, expect, it } from 'vitest'

const read = (file: string) => readFileSync(resolve(__dirname, file))
const manifest = JSON.parse(read('../public/manifest.webmanifest').toString())

describe('web app manifest', () => {
  it('declares the SVG icon, and the file exists', () => {
    expect(manifest.icons).toEqual([{ src: '/icon.svg', sizes: 'any', type: 'image/svg+xml', purpose: 'any' }])
    expect(read('../public/icon.svg').toString()).toContain('<svg')
  })

  it('starts at the root scope', () => {
    expect(manifest.start_url).toBe('/')
    expect(manifest.scope).toBe('/')
  })

  it('uses the light background token as theme and background colour', () => {
    const light = /--bg:\s*(#[0-9a-f]{6})/i.exec(read('theme.css').toString())![1]
    expect(manifest.theme_color).toBe(light)
    expect(manifest.background_color).toBe(light)
  })
})
