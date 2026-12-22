import { Play, CircleStop, Bot, Cpu, Tags, ScanText, Library, FileSearch, GitBranch, Repeat, ListRestart,
  Split, Merge, Variable, Combine, FileText, ListFilter, Plug, Globe, CodeXml, MessageSquarePlus, MessagesSquare,
  UserCheck, Workflow } from '@lucide/vue'
import type { Kind, Options } from './workflow'

function node(title:string, icon:typeof Bot, desc:string, initial='', config:Options={}) {
  return {title,icon,desc,initial,config}
}
export const catalog = {
  START: node('开始',Play,'接收工作流输入'),
  END: node('结束',CircleStop,'返回最终结果'),
  AGENT: node('智能体',Bot,'AgentScope ReAct','请概括用户输入。'),
  LLM: node('大模型',Cpu,'单次调用模型','请简洁回答用户的问题。'),
  CLASSIFY: node('意图分类',Tags,'按意图选择路径','故障,其他'),
  EXTRACT: node('参数提取',ScanText,'提取 JSON 字段','city,device'),
  KNOWLEDGE: node('知识库检索',Library,'检索本地知识段落','',{limit:'3'}),
  DOCUMENT: node('文档解析',FileSearch,'提取文档正文'),
  CONDITION: node('条件分支',GitBranch,'比较输入与条件','停机'),
  LOOP: node('循环',Repeat,'重复处理前次结果','{{previous}}',{limit:'3'}),
  ITERATE: node('迭代',ListRestart,'逐项处理列表','{{item}}',{limit:'50'}),
  PARALLEL: node('并行',Split,'同时运行两条路径'),
  JOIN: node('汇聚',Merge,'等待并合并两路输出'),
  ASSIGN: node('变量赋值',Variable,'更新工作流或会话变量','result'),
  AGGREGATE: node('变量聚合',Combine,'合并不同来源的值','{{input}}',{mode:'join'}),
  TEMPLATE: node('文本模板',FileText,'组合输入与固定文本','{{input}}'),
  LIST: node('列表处理',ListFilter,'去重、排序、计数等','',{mode:'unique'}),
  MCP: node('MCP 工具',Plug,'直接调用指定工具','{"q":"{{input}}"}'),
  HTTP: node('HTTP 请求',Globe,'访问允许的服务','',{method:'GET'}),
  CODE: node('代码执行',CodeXml,'受限 SpEL 表达式','#input'),
  INPUT: node('用户输入',MessageSquarePlus,'暂停并等待补充','请补充信息'),
  OUTPUT: node('消息输出',MessagesSquare,'向对话发送中间结果','{{input}}'),
  APPROVAL: node('人工审核',UserCheck,'等待通过或驳回','请审核以下内容\n{{input}}'),
  SUBFLOW: node('子工作流',Workflow,'调用已保存的版本'),
} satisfies Record<Kind,ReturnType<typeof node>>

export const groups:{title:string; items:Kind[]}[] = [
  {title:'基础',items:['START','END']},
  {title:'AI',items:['AGENT','LLM','CLASSIFY','EXTRACT']},
  {title:'知识',items:['KNOWLEDGE','DOCUMENT']},
  {title:'逻辑',items:['CONDITION','LOOP','ITERATE','PARALLEL','JOIN']},
  {title:'数据',items:['ASSIGN','AGGREGATE','TEMPLATE','LIST']},
  {title:'工具',items:['MCP','HTTP','CODE']},
  {title:'交互',items:['INPUT','OUTPUT','APPROVAL']},
  {title:'复用',items:['SUBFLOW']},
]
export function ports(kind:Kind,value:string) {
  if (kind==='CLASSIFY') return value.split(/[,，\n]/).slice(0,2)
  if (kind==='APPROVAL') return ['通过','驳回']
  if (kind==='PARALLEL') return ['路径 A','路径 B']
  return ['是','否']
}
