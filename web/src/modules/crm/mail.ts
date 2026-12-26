export interface OwnMailChoice { share: string; skip: string[] }
export const SHARES = [
  { key: 'NOTHING', title: 'Only that there was an email' },
  { key: 'SUBJECT', title: 'The subject too' },
  { key: 'ALL', title: 'The whole email' },
]
