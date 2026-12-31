import { globalIgnores } from 'eslint/config'
import { vueTsConfigs, withVueTs } from '@vue/eslint-config-typescript'
import vue from 'eslint-plugin-vue'

export default withVueTs(
  globalIgnores(['dist/**', 'dist-ssr/**', 'coverage/**']),
  vue.configs['flat/essential'],
  vueTsConfigs.recommended,
)
