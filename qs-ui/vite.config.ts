import {defineConfig} from 'vitest/config'
import react from '@vitejs/plugin-react'

export default defineConfig({
  plugins:[react()],
  define:{'process.env.NODE_ENV': JSON.stringify(process.env.VITEST ? 'test' : 'production')},
  build:{
    outDir:'target/generated-resources/META-INF/resources/components',
    sourcemap:'hidden',
    lib:{entry:'src/frontend/index.tsx',name:'QueryStudioFile',formats:['iife'],fileName:()=> 'file.js'}
  },
  test:{
    include:['src/frontend/**/*.test.{ts,tsx}'],
    reporters:['default','junit'],
    outputFile:{junit:'../test-reports/qs-ui/component-tests.xml'},
    coverage:{provider:'v8',reportsDirectory:'../test-reports/qs-ui/component-coverage',reporter:['text','json-summary'],
      include:['src/frontend/*.ts','src/frontend/*.tsx'],exclude:['src/frontend/*.test.*'],
      // API and state code is plain .ts, components are .tsx. Every .ts file has to meet this by itself.
      thresholds:{perFile:true,'src/frontend/*.ts':{branches:80}}}
  }
})
