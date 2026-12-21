import {expect, test} from 'vitest'
import {checkDesigner} from './designer'

const runId = '4ca47800-0750-4867-935b-634042226fed'
const data = {runId,columns:[{name:'price',type:'DECIMAL'}],rows:[['99.99'],[null]],durationMs:3,truncated:false}
const ok = (value:unknown) => ({ok:true,status:200,data:value})

test('accept typed example, grid and rows, including exact numbers and nulls',()=>{
  const grid={revision:1,changed:true,lastColumn:0,design:{sources:[],columns:[],criteria:[],joins:[]}}
  expect(checkDesigner('edits',ok(grid))).toEqual(ok(grid))
  expect(checkDesigner('example',ok({sql:'SELECT 1'})).ok).toBe(true)
  expect(checkDesigner('runs',ok(data))).toEqual(ok(data))
})

test('reject malformed success payloads and keep a server parameter diagnostic',()=>{
  expect(checkDesigner('runs',ok({...data,rows:[[]]})).ok).toBe(false)
  expect(checkDesigner('edits',ok({revision:2,design:{columns:[{}]}})).ok).toBe(false)
  expect(checkDesigner('example',ok({sql:42})).ok).toBe(false)
  const invalid={ok:false,status:422,data:{parameter:'price',message:'Invalid price'}}
  expect(checkDesigner('runs',invalid)).toEqual(invalid)
})

test('validate both the field list and the aggregate identifiers before rendering menus',()=>{
  const source={alias:'C',fields:['C.*','city'],totals:{city:['COUNT']}}
  const menus={sources:[source],qualified:['C.*','C.city'],expression:['AVG'],other:['GROUP_BY']}
  expect(checkDesigner('choices',ok(menus))).toEqual(ok(menus))
  expect(checkDesigner('choices',ok({...menus,other:['UNKNOWN']})).ok).toBe(false)
  expect(checkDesigner('choices',ok({...menus,sources:[{...source,fields:[5]}]})).ok).toBe(false)
})

test('source replies preserve card metadata and reject malformed references',()=>{
  const field={name:'customer_id',type:'INTEGER',key:false,nullable:false,references:{table:['Customers'],column:'customer_id'}}
  const grid={revision:1,changed:true,lastColumn:0,design:{sources:[{alias:'O',table:['Orders']}],columns:[],criteria:[],joins:[]},
    added:{alias:'O',fields:[field]}}
  expect(checkDesigner('edits',ok(grid))).toEqual(ok(grid))
  expect(checkDesigner('edits',ok({...grid,added:{alias:'O',fields:[{...field,references:{}}]}})).ok).toBe(false)
})

test('verify SQL working copies and compiler diagnostics including repairable designs',()=>{
  const design={sources:[],columns:[{id:'k7',expression:'1'}],criteria:[{},{}],joins:[]}
  const parsed={representable:true,lastColumn:7,design,fields:{},diagnostics:[]}
  const compiled={revision:3,canonicalSql:'SELECT 1',targetSql:'SELECT 1',columns:[],parameters:[],diagnostics:[]}
  expect(checkDesigner('sql:parse',ok(parsed))).toEqual(ok(parsed))
  expect(checkDesigner('design:compile',ok(compiled))).toEqual(ok(compiled))
  expect(checkDesigner('design:compile',ok({...compiled,targetSql:null})).ok).toBe(false)
  expect(checkDesigner('sql:parse',ok({...parsed,design:null})).ok).toBe(false)
  const repair={ok:false,status:422,data:{...parsed,diagnostics:[{element:'column',column:'k7',message:'Missing'}]}}
  const rejected={...repair,data:{...compiled,targetSql:null,diagnostics:repair.data.diagnostics}}
  expect(checkDesigner('design:compile',rejected)).toEqual(rejected)
  expect(checkDesigner('sql:parse',repair)).toEqual(repair)
  expect(checkDesigner('sql:parse',{...repair,data:{design:{}}}).kind).toBe('invalid')
})
