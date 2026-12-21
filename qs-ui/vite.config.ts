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
    coverage:{provider:'v8',reportsDirectory:'target/component-coverage',reporter:['text','json-summary'],
      include:['src/frontend/*.ts','src/frontend/*.tsx'],exclude:['src/frontend/*.test.*'],
      thresholds:{'src/frontend/client.ts':{branches:80}}}
  }
})
