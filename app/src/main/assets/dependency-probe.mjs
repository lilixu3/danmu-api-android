// Evaluated by a throwaway Node process with read access to the candidate and shared modules only.
import { existsSync, readFileSync } from "node:fs";
import { createRequire } from "node:module";
import { pathToFileURL } from "node:url";

const root = pathToFileURL(process.argv[1] + "/");
const entry = new URL("worker.js", root);
if (existsSync(entry)) {
    const worker = await import(entry);
    if (typeof (worker.handleRequest ?? worker.handleRequestWithTrace) !== "function") {
        throw new Error("Missing worker handler");
    }
    const adapter = new URL("utils/dan-any.js", root);
    if (existsSync(adapter)) {
        const api = await import(adapter);
        const input = { count: 1, comments: [{ p: "1.05,1,16777215,test", m: "probe text" }] };
        for (const backend of api.setDanAnyBackendForTest ? ["js", "wasm"] : [null]) {
            if (backend) api.setDanAnyBackendForTest(backend);
            const xml = await api.convertDanAny(input, api.danAnyFormats?.includes("bili.xml") ? "bili.xml" : "xml");
            if (!xml?.data?.includes("probe text") || (backend && api.getDanAnyBackend() !== backend)) {
                throw new Error("Danmu conversion failed");
            }
            if (api.runWithDanAnyMode && api.parseDanAny) {
                const parsed = await api.runWithDanAnyMode("lite", () =>
                    api.parseDanAny(Buffer.from(xml.data), { filename: "test.xml" }));
                if (parsed.comments?.[0]?.m !== "probe text") throw new Error("Lite parsing failed");
            }
        }
    }
} else {
    // An installed-core repair only stages its package.json and replacement dependencies.
    const resolve = createRequire(entry).resolve;
    const deps = JSON.parse(readFileSync(new URL("package.json", root))).dependencies ?? {};
    if (deps["@ani-uni/dan-any"]) {
        for (const name of ["@ani-uni/dan-any", "@dan-uni/dan-any"]) {
            await import(pathToFileURL(resolve(name + "/adapters/catalog")));
        }
    } else if (deps["@dan-uni/dan-any"]) {
        await import(pathToFileURL(resolve("@dan-uni/dan-any/adapters")));
    }
}
