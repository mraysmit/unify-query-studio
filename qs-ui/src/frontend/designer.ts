import {z} from 'zod'
import type {components} from '../../target/generated/api'

type Schemas = components['schemas']
const text=z.string().nullish()
const flag=z.boolean().nullish()
const index=z.number().int().nonnegative()
const end=z.object({source:z.string(),column:z.string()})
export const designSchema=z.object({
    sources:z.array(z.object({alias:z.string(),table:z.array(z.string()).nonempty()})),
    joins:z.array(z.object({type:z.string(),left:end,right:end})),
    columns:z.array(z.object({id:z.string(),table:text,field:text,expression:text,alias:text,
      total:text,sort:text,crosstab:text,show:flag})),
    criteria:z.array(z.record(z.string(),z.string())),
    totals:flag,uniqueValues:flag,uniqueRecords:flag,outputAllFields:flag,crosstab:flag,
    topValues:index.nullish(),topPercent:z.number().nullish(),
    parameterTypes:z.record(z.string(),z.string()).nullish(),columnHeadings:z.array(z.string()).nullish()
  })
export const addedCard=z.object({
  alias:z.string(),fields:z.array(z.object({
    name:z.string(),type:z.string(),key:z.boolean(),nullable:z.boolean(),
    references:z.object({table:z.array(z.string()),column:z.string()}).nullish()
  }))
}).nullish()
const grid:z.ZodType<Schemas['GridResult']>=z.object({
  added:addedCard,
  revision:index,changed:z.boolean(),
  design:designSchema
})
const rows:z.ZodType<Schemas['PreviewRows']>=z.object({
  runId:z.uuid(),truncated:z.boolean(),durationMs:index,
  columns:z.array(z.object({name:z.string(),type:z.string()})),
  rows:z.array(z.array(z.union([z.string(),z.number(),z.boolean(),z.null()])))
}).refine(result=>result.rows.every(row=>row.length===result.columns.length))
const example:z.ZodType<Schemas['Example']>=z.object({sql:z.string().min(1)})
const totals=z.array(z.enum(['GROUP_BY','SUM','AVG','MIN','MAX','COUNT','STDEV','VAR','EXPRESSION','WHERE']))
const choices:z.ZodType<Schemas['GridChoices']>=z.object({
  qualified:z.array(z.string()),expression:totals,other:totals,
  sources:z.array(z.object({alias:z.string(),fields:z.array(z.string()),totals:z.record(z.string(),totals)}))
})
const schemas={edits:grid,runs:rows,example,choices}
type Response={ok:boolean,status:number,data:unknown,kind?:string}

export function checkDesigner(operation:keyof typeof schemas, response:Response) {
  if(!response.ok) return response
  const parsed=schemas[operation].safeParse(response.data)
  if(parsed.success) return {...response,data:parsed.data}
  return {ok:false,status:response.status,kind:'invalid',data:{message:'The designer response could not be verified.'}}
}
