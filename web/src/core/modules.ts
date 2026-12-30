import type { Component } from 'vue'
import type { RouteRecordRaw } from 'vue-router'

/** The headings of the menu, in this order. */
export const menuGroups = ['Your own', 'Work together', 'Sell', 'Stock and supply', 'Services', 'People', 'Money and control', 'Manage'] as const
export type MenuGroup = (typeof menuGroups)[number]

/** Something a new company does once in this module. It is done when the first record of this type exists. */
export interface FirstStep {
  type: string
  title: string
  /** Why it helps, in one short sentence. */
  text: string
  /** The place to do it, when that is not the form of a new record. */
  to?: string
  /** Others need it, so it stands with the steps for the whole company. */
  early?: boolean
}

/** A module's own screens. Lists and forms need nothing here; they come from its record types. */
export interface WebModule {
  key: string
  title: string
  icon: string
  /** An icon for each of the module's record types. */
  icons?: Record<string, string>
  /** Something extra beside a record of a given type. It is given `type` and `record`. '*' is beside every record. */
  panels?: Record<string, Component>
  /** Record types whose newest picture is shown in lists. */
  pictures?: string[]
  /** Lower numbers come first in the menu. */
  order: number
  /** The heading it stands under in the menu. Without one it is under Your own. */
  group?: MenuGroup
  /** Screens of the module's own. Those marked first come before its lists. */
  links?: { to: string; title: string; icon: string; permission?: string; first?: boolean }[]
  /** What a new company does first here, in this order. Shown on the home page and under First steps. */
  firstSteps?: FirstStep[]
  routes?: RouteRecordRaw[]
  /** How many things wait for the person, shown next to the module in the menu. */
  badge?: () => number
  /** Runs beside every screen while somebody works in a company, such as for live updates. */
  always?: Component
}

const found = import.meta.glob<{ default: WebModule }>('../modules/*/index.ts', { eager: true })
export const webModules = Object.values(found).map((m) => m.default).sort((a, b) => a.order - b.order)
export const hasPictures = (type: string) => webModules.some((m) => m.pictures?.includes(type))
export const panelsFor = (type: string) => webModules.flatMap((m) => [m.panels?.[type], m.panels?.['*']].filter((p) => !!p))
