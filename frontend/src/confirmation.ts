import { inject, type InjectionKey } from 'vue'

export type Confirmation = {
  title: string
  message: string
  action: string
  danger?: boolean
}

export const confirmationKey: InjectionKey<(options: Confirmation) => Promise<boolean>> = Symbol('confirmation')
export function useConfirmation() { return inject(confirmationKey)! }
