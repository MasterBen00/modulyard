export const kitSetupPaths = {
  wholesale: {
    practice: '/how-it-works/?kit=wholesale#wholesale-first-run', demo: '/demo/wholesale-sandbox/',
    practiceLabel: 'Follow the Wholesale first-sale checklist',
  },
  retail: {
    practice: '/how-it-works/retail/#retail-first-run', demo: '/demo/retail-sandbox/',
    practiceLabel: 'Follow the Retail checkout checklist',
  },
  agency: {
    practice: '/demo/#agency-workflow', demo: '/demo/agency-sandbox/',
    practiceLabel: 'See the Agency steps in the real interface',
  },
  'online-shop': {
    practice: '/how-it-works/kits/online-shop/#practice', demo: '/kits/online-shop/',
    practiceLabel: 'Follow the Online Shop order checklist',
  },
} as const;

export type GuidedKit = keyof typeof kitSetupPaths;

export function kitSetupHref(id: string) {
  return Object.hasOwn(kitSetupPaths, id) ? `/how-it-works/kits/${id}/` : `/how-it-works/?kit=${id}#generate`;
}
