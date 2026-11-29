// 临时状态服务：引擎还没重启、插件还没加载时，先让它跑起来（逻辑和插件同一份）。
import { apply } from '/root/.dsh/dsh-go/plugins/local-whale-state/lib/index.js'
apply({ on: () => {} })
