import {ConfigProvider, type ThemeConfig} from 'antd'
import type {ReactNode} from 'react'

// Unify D16, shared by every React entry point. Keep the native page styles scoped to their pages.
const suite: ThemeConfig = {
  token: {
    // Ant emits every button preset, including the former violet accent, even for text buttons.
    colorPrimary:'#2c60ce', colorLink:'#2c60ce', colorPrimaryBg:'#edf3ff', purple:'#2c60ce',
    colorText:'#1b2d47', colorTextSecondary:'#68778b', colorBgLayout:'#f4f7fb', colorBgContainer:'#ffffff',
    colorBorder:'#9aa9be', colorBorderSecondary:'#e1e7ef',
    colorSuccess:'#008f83', colorWarning:'#ad7018', colorError:'#bd3e4e',
    colorPrimaryBorder:'#75a2ff', lineWidthFocus:3, borderRadius:10,
    fontFamily:'Inter, "Segoe UI", Arial, sans-serif',
    fontFamilyCode:'"Cascadia Code", "SFMono-Regular", Consolas, monospace'
  },
  components: {
    Layout:{headerBg:'#11223b', siderBg:'#11223b', headerColor:'#a7b6cd'},
    Menu:{darkItemBg:'#11223b', darkItemColor:'#a7b6cd'}
  }
}

export function SuiteTheme({children}:{children:ReactNode}) {
  return <ConfigProvider theme={suite}>{children}</ConfigProvider>
}
