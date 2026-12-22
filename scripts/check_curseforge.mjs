#!/usr/bin/env node
// Checks the CurseForge side before anything is built: the project ID is Living World's own project, both keys are
// there and accepted, and what is already up. Prints no key. Any problem fails the run, a dry run included, so a
// missing key shows up in the test publish and not half-way through a release.
//
// Env: CURSEFORGE_ID, CURSEFORGE_API_KEY, CURSEFORGE_TOKEN, CURSEFORGE_SLUG

const { CURSEFORGE_ID: id, CURSEFORGE_API_KEY: apiKey, CURSEFORGE_TOKEN: token, CURSEFORGE_SLUG: slug } = process.env;
const problems = [];

async function read(url, headers) {
  const res = await fetch(url, { headers: { Accept: "application/json", ...headers } });
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  return res.json();
}

if (!id) problems.push("CURSEFORGE_ID is empty");
if (!apiKey) problems.push("secret CURSEFORGE_API_KEY is missing");
if (!token) problems.push("secret CURSEFORGE_TOKEN is missing");

if (id && apiKey) {
  try {
    const mod = (await read(`https://api.curseforge.com/v1/mods/${id}`, { "x-api-key": apiKey })).data;
    console.log(`Project ${mod.id}: ${mod.name} (${mod.slug}), status ${mod.status}`);
    if (slug && mod.slug !== slug) problems.push(`project ${id} is "${mod.slug}", not "${slug}"`);
    const files = (await read(`https://api.curseforge.com/v1/mods/${id}/files?pageSize=50`, { "x-api-key": apiKey })).data;
    for (const f of files) console.log(`  ${f.fileDate}  ${f.fileName}  [${f.gameVersions.join(", ")}]  status ${f.fileStatus}`);
  } catch (e) {
    problems.push(`the project could not be read with CURSEFORGE_API_KEY (${e.message})`);
  }
}
if (token) {
  try {
    const versions = await read("https://minecraft.curseforge.com/api/game/versions", { "X-Api-Token": token });
    console.log(`Upload token accepted (${versions.length} game versions)`);
  } catch (e) {
    problems.push(`CurseForge refused CURSEFORGE_TOKEN (${e.message})`);
  }
}

for (const p of problems) console.log(`::error::${p}`);
process.exit(problems.length ? 1 : 0);
