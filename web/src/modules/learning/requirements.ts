export const requirementStatus = {
  OUTSTANDING: 'Outstanding',
  OVERDUE: 'Overdue',
  COMPLETE: 'Complete',
  RENEWAL_DUE: 'Renewal due',
  EXEMPT: 'Exempt',
}

export type RequirementStatus = keyof typeof requirementStatus
