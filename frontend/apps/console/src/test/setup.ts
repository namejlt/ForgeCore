function createStorage(): Storage {
 let values: { [key: string]: string } = {}
 return {
 get length() { return Object.keys(values).length },
 clear() { values = {} },
 getItem(key: string) { return Object.prototype.hasOwnProperty.call(values, key) ? values[key] : null },
 key(index: number) { return Object.keys(values)[index] ?? null },
 removeItem(key: string) { delete values[key] },
 setItem(key: string, value: string) { values[key] = String(value) },
 }
}
Object.defineProperty(globalThis, "localStorage", { value: createStorage(), configurable: true })
Object.defineProperty(globalThis, "sessionStorage", { value: createStorage(), configurable: true })
