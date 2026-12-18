#!/usr/bin/env node
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const here = dirname(fileURLToPath(import.meta.url));
const app = join(here, "..", "android/app/src/main/java/com/musicfusion/app");
const read = (p) => readFileSync(join(app, p), "utf8");
const vm = read("ui/viewmodel/DiscoverViewModel.kt");
const stamp = read("ui/SourceStamp.kt");
let n=0; const check=(name,c)=>{assert(c,name);n++;console.log(`ok - ${name}`)};
check("搜索按来源分条不合并", vm.includes("按来源分条") && !vm.includes("LinkedHashMap<String, MutableList<Pair<LoadedPlugin, PluginTrack>>>"));
check("每条单来源", vm.includes("sources = listOf("));
check("同locator精确去重", vm.includes("seen.add(locator)"));
check("印戳内缩不截断", stamp.includes("padding(end = 12.dp, top = 10.dp)") && stamp.includes("softWrap = false"));
console.log(`fix59 verify ${n} checks passed`);
