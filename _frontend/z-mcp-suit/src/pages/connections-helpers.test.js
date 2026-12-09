import test from 'node:test'
import assert from 'node:assert/strict'
import { buildArguments, prettyBody, statusTag, toolParams } from './connections-helpers.js'

test('toolParams 从 JSON schema 抽出表单行', () => {
    const tool = {
        name: 'kb_search',
        schema: {
            type: 'object',
            properties: {
                kbId: {type: 'string', description: '知识库 ID'},
                topK: {type: 'integer', description: '返回条数'},
                filter: {type: 'object'},
            },
            required: ['kbId'],
        },
    }
    assert.deepEqual(toolParams(tool), [
        {name: 'kbId', type: 'string', required: true, description: '知识库 ID'},
        {name: 'topK', type: 'integer', required: false, description: '返回条数'},
        {name: 'filter', type: 'object', required: false, description: ''},
    ])
    assert.deepEqual(toolParams(null), [])
    assert.deepEqual(toolParams({name: 'x'}), [])
})

test('buildArguments 按类型收口并校验必填', () => {
    const params = [
        {name: 'kbId', type: 'string', required: true, description: ''},
        {name: 'topK', type: 'integer', required: false, description: ''},
        {name: 'flag', type: 'boolean', required: false, description: ''},
        {name: 'scope', type: 'object', required: false, description: ''},
    ]
    assert.deepEqual(
        buildArguments(params, {kbId: ' kb-1 ', topK: '5', flag: 'true', scope: '{"a":1}'}),
        {kbId: 'kb-1', topK: 5, flag: true, scope: {a: 1}},
    )
    assert.throws(() => buildArguments(params, {topK: '5'}), /必填参数 kbId/)
    assert.throws(() => buildArguments(params, {kbId: 'x', scope: '{bad}'}), /参数 scope 不是合法 JSON/)
})

test('statusTag 区分未发出、AK 失效与成败', () => {
    assert.deepEqual(statusTag(null), {label: '请求未发出', color: 'gold'})
    assert.deepEqual(statusTag({status: 0}), {label: '请求未发出', color: 'gold'})
    assert.deepEqual(statusTag({status: 401}), {label: '401 AK 无效或未覆盖本服务', color: 'red'})
    assert.deepEqual(statusTag({status: 200}), {label: '状态 200', color: 'green'})
    assert.deepEqual(statusTag({status: 502}), {label: '状态 502', color: 'red'})
})

test('prettyBody 美化 JSON、原样保留纯文本', () => {
    assert.equal(prettyBody('{"a":1}'), '{\n  "a": 1\n}')
    assert.equal(prettyBody('plain text'), 'plain text')
    assert.equal(prettyBody(''), '')
})
