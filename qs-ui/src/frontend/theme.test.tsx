// @vitest-environment jsdom
import {render, screen} from '@testing-library/react'
import {expect, test} from 'vitest'
import {theme} from 'antd'
import {SuiteTheme} from './theme'

function ReadTokens() {
  const {token} = theme.useToken()
  return <output>{JSON.stringify(token)}</output>
}

test('Ant Design controls receive the Unify palette, typography and corners', () => {
  const view = render(<SuiteTheme><ReadTokens/></SuiteTheme>)
  expect(JSON.parse(screen.getByRole('status').textContent!)).toMatchObject({
    colorPrimary:'#2c60ce', colorText:'#1b2d47', colorBgLayout:'#f4f7fb', colorBgContainer:'#ffffff',
    colorBorder:'#9aa9be', colorBorderSecondary:'#e1e7ef', colorPrimaryBg:'#edf3ff',
    colorSuccess:'#008f83', colorWarning:'#ad7018', colorError:'#bd3e4e', borderRadius:10,
    fontFamily:'Inter, "Segoe UI", Arial, sans-serif', fontFamilyCode:expect.stringContaining('Cascadia Code')
  })
  view.unmount()
})
