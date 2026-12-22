import {inject,type InjectionKey,type Ref} from 'vue'
import type {Definition} from './workflow'
import type {EnvironmentEntry} from './api'

export const variableKey:InjectionKey<{
  definitions:Ref<Definition[]>
  environment:Ref<EnvironmentEntry[]>
  manage:()=>void
}>=Symbol('workflow variables')
export function useVariables(){ return inject(variableKey)! }
