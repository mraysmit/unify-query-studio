// @vitest-environment jsdom
import {act, fireEvent, screen} from '@testing-library/react'
import {expect, test} from 'vitest'
import axe from 'axe-core'
import {mountQueryTabs} from './index'

test('the open-query strip keeps the title, exposes unsaved names and emits one intent per action',async()=>{
  const parent=document.createElement('main')
  const title=document.createElement('span')
  title.textContent='Cities'
  parent.append(title)
  document.body.append(parent)
  const calls:unknown[]=[]
  const strip=mountQueryTabs(title,(...args)=>calls.push(args))
  const items=[{key:'a',name:'Cities',dirty:true},{key:'b',name:'Orders',dirty:false}]
  try {
    act(()=>strip.update({items,active:'a'}))
    const first=screen.getByRole('tab',{name:'Cities, unsaved'})
    expect(first.getAttribute('aria-selected')).toBe('true')
    act(()=>strip.update({items,active:'a'}))
    fireEvent.keyDown(first,{key:'End'})
    act(()=>strip.update({items,active:'b'}))
    const second=screen.getByRole('tab',{name:'Orders'})
    expect(document.activeElement).toBe(second)
    fireEvent.keyDown(second,{key:'Home'})
    fireEvent.keyDown(second,{key:'Shift'})
    fireEvent.click(first)
    const close=screen.getByRole('button',{name:'Close Orders'})
    fireEvent.keyDown(close,{key:'ArrowLeft'})
    fireEvent.click(close)
    expect(calls).toEqual([['selectQuery','b'],['selectQuery','a'],['selectQuery','a'],['closeQuery','b']])
    const checks=await axe.run(parent,{rules:{'color-contrast':{enabled:false}}})
    expect(checks.violations.map(v=>v.id)).toEqual([])
    fireEvent.click(screen.getByRole('button',{name:'All open queries'}))
    fireEvent.click(await screen.findByRole('menuitem',{name:'Cities, unsaved'}))
    expect(calls.at(-1)).toEqual(['selectQuery','a'])
    act(()=>strip.update({items:[],active:null}))
    fireEvent.click(screen.getByRole('button',{name:'New query'}))
    fireEvent.click(screen.getByRole('button',{name:'Open'}))
    expect(calls.slice(-2)).toEqual([['newQuery'],['openList']])
    act(()=>strip.update(null))
    expect(title.hidden).toBe(false)
    expect(title.parentElement).toBe(parent)
  } finally {
    act(()=>strip.dispose())
    parent.remove()
  }
})
