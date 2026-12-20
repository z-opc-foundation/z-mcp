package com.zifang.z.demo.template;

/** 非白名单模板类：包在 *.template 下但不在门面白名单里，不得被误暴露。 */
public class FakeTemplate {

    public String hello() {
        return "hi";
    }
}
