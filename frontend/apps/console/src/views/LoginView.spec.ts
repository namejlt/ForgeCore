import { flushPromises, mount } from "@vue/test-utils"
import Antd from "ant-design-vue"
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"
import LoginView from "./LoginView.vue"

const mocks = vi.hoisted(function () {
 return { login: vi.fn(), push: vi.fn() }
})

vi.mock("vue-router", function () {
 return { useRouter: function () { return { push: mocks.push } } }
})

vi.mock("../stores/auth", function () {
 return { useAuthStore: function () { return { login: mocks.login } } }
})

describe("LoginView", function () {
 beforeEach(function () {
 mocks.login.mockReset()
 mocks.push.mockReset()
 mocks.login.mockResolvedValue(undefined)
 })

 afterEach(function () {
 document.body.innerHTML = ""
 })

 it("submits credentials when the login button is clicked", async function () {
 const wrapper = mount(LoginView, {
 attachTo: document.body,
 global: { plugins: [Antd] },
 })
 const inputs = wrapper.findAll("input")
 await inputs[0].setValue("FORGECORE")
 await inputs[1].setValue("admin")
 await inputs[2].setValue("LocalAdmin123!")
 await wrapper.find("button").trigger("click")
 await flushPromises()
 expect(mocks.login).toHaveBeenCalledWith("FORGECORE", "admin", "LocalAdmin123!")
 expect(mocks.push).toHaveBeenCalledWith("/dashboard")
 wrapper.unmount()
 })
})
