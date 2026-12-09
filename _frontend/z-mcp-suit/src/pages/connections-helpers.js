// 连接页纯函数：工具入参表单化、试调结果标签与响应美化（对位 FB schema-params / statusTag / pretty）。

const JSON_TYPES = new Set(['object', 'array'])
const NUMBER_TYPES = new Set(['number', 'integer'])

/** 工具 JSON schema → 表单行 [{name,type,required,description}]。 */
export function toolParams(tool) {
    const schema = tool?.schema
    if (!schema || typeof schema !== 'object') return []
    const properties = schema.properties && typeof schema.properties === 'object' ? schema.properties : {}
    const required = Array.isArray(schema.required) ? schema.required : []
    return Object.entries(properties).map(([name, spec]) => ({
        name,
        type: spec && typeof spec.type === 'string' ? spec.type : 'string',
        required: required.includes(name),
        description: typeof spec?.description === 'string' ? spec.description : '',
    }))
}

/** 表单字符串值 → 尝试按 schema 类型收口的入参对象；失败抛 Error 带参数名。 */
export function buildArguments(params, values) {
    const payload = {}
    for (const row of params) {
        const raw = (values[row.name] ?? '').trim()
        if (!raw) continue
        try {
            if (NUMBER_TYPES.has(row.type)) payload[row.name] = Number(raw)
            else if (row.type === 'boolean') payload[row.name] = raw === 'true'
            else if (JSON_TYPES.has(row.type)) payload[row.name] = JSON.parse(raw)
            else payload[row.name] = raw
        } catch {
            throw new Error(`参数 ${row.name} 不是合法 JSON`)
        }
    }
    const missing = params.find((row) => row.required && !(values[row.name] ?? '').trim())
    if (missing) throw new Error(`必填参数 ${missing.name} 未填写`)
    return payload
}

/** 试调结果 → 展示标签：0=未发出，401=AK 无效，其余按码段给色。 */
export function statusTag(result) {
    if (!result || result.status === 0) return {label: '请求未发出', color: 'gold'}
    if (result.status === 401) return {label: '401 AK 无效或未覆盖本服务', color: 'red'}
    return {
        label: `状态 ${result.status}`,
        color: result.status < 400 ? 'green' : 'red',
    }
}

/** 响应正文美化：能解析成 JSON 就缩进，否则原样。 */
export function prettyBody(body) {
    if (!body) return ''
    try {
        return JSON.stringify(JSON.parse(body), null, 2)
    } catch {
        return body
    }
}
