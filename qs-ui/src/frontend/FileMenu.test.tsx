// @vitest-environment jsdom
import {render, screen, cleanup} from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import {afterEach, expect, test} from 'vitest'
import axe from 'axe-core'
import {FileMenu} from './FileMenu'

afterEach(cleanup)

test('the File menu renders server capabilities and sends each keyboard or pointer intent once', async () => {
  const actions: string[] = []
  const user = userEvent.setup()
  const props = {project:false, page:'infoPage', enabled:{newQuery:true,backstageSave:false},
    onAction:(id:string) => actions.push(id)}
  const view = render(<nav aria-label="File"><FileMenu {...props}/></nav>)
  expect(screen.getByRole('button',{name:'Query info'}).getAttribute('aria-current')).toBe('page')
  expect(screen.queryByRole('button',{name:'Close project'})).toBeNull()
  screen.getByRole('button',{name:'New query'}).focus()
  await user.keyboard('{Enter}')
  await user.click(screen.getByRole('button',{name:'Save query'}))
  expect(actions).toEqual(['newQuery'])
  view.rerender(<nav aria-label="File"><FileMenu {...props} project enabled={{newQuery:true,backstageSave:true}}/></nav>)
  await user.click(screen.getByRole('button',{name:'Save query'}))
  expect(actions).toEqual(['newQuery','backstageSave'])
  expect(screen.queryByRole('button',{name:'Close database'})).toBeNull()
  expect((await axe.run(view.container, {rules: {'color-contrast':{enabled:false}}})).violations).toEqual([])
})
