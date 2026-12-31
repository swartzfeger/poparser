import { execFileSync } from 'node:child_process';
import { statSync } from 'node:fs';
import { basename, join } from 'node:path';

const [mode, repo, target, tag, directory] = process.argv.slice(2);
const version = /^POParserV(\d+\.\d+\.\d+)$/.exec(tag ?? '')?.[1];
if (!['draft', 'attach'].includes(mode) || !/^[\w.-]+\/[\w.-]+$/.test(repo ?? '') ||
    !/^[a-f0-9]{40}$/.test(target ?? '') || !version || !directory) {
  throw new Error('Usage: node tools/windows-release-draft.mjs draft|attach OWNER/REPO COMMIT POPARSER_TAG DIRECTORY');
}

function run(command, args) {
  return execFileSync(command, args, { encoding: 'utf8', stdio: ['ignore', 'pipe', 'inherit'] }).trim();
}

const gh = (...args) => run('gh', args);
const remoteTag = run('git', ['ls-remote', '--tags', `https://github.com/${repo}.git`, `refs/tags/${tag}`]);
const releases = JSON.parse(gh('api', '--paginate', '--slurp', `repos/${repo}/releases?per_page=100`))
  .flat().filter(release => release.tag_name === tag);

if (releases.length > 1) throw new Error(`Multiple releases match ${tag}; resolve them on GitHub first.`);
const existing = releases[0];
if (remoteTag || (existing && !existing.draft)) {
  if (mode === 'attach') throw new Error(`${tag} is already tagged or published. Use the build artifacts for a manual update.`);
  console.log(`${tag} is already tagged or published; nothing changed.`);
  process.exit(0);
}
if (existing && existing.target_commitish !== target) {
  throw new Error(`The ${tag} draft points to ${existing.target_commitish}, not ${target}. Nothing was changed.`);
}

const assets = mode === 'attach' ? ['exe', 'msi'].map(ext => join(directory, `PO.Parser-${version}.${ext}`)) : [];
for (const asset of assets) {
  const info = statSync(asset);
  if (!info.isFile() || info.size === 0) throw new Error(`Missing or empty installer: ${asset}`);
}

if (!existing) {
  console.log(gh('release', 'create', tag, ...assets, '--repo', repo, '--target', target,
    '--title', `PO Parser v${version}`, '--notes-file', join(directory, 'release-notes.md'), '--draft'));
} else {
  if (mode === 'attach') {
    for (const asset of assets) {
      const name = basename(asset);
      const current = JSON.parse(gh('api', `repos/${repo}/releases/${existing.id}`));
      if (!current.draft || current.tag_name !== tag || current.target_commitish !== target) {
        throw new Error(`The ${tag} draft changed while attaching installers. Remaining assets were not uploaded.`);
      }
      if (current.assets.some(item => item.name === name)) {
        console.log(`${name} is already attached; kept the existing asset.`);
        continue;
      }
      gh('api', '--method', 'POST', '-H', 'Content-Type: application/octet-stream', '--input', asset,
        `https://uploads.github.com/repos/${repo}/releases/${existing.id}/assets?name=${encodeURIComponent(name)}`);
      console.log(`Attached ${name}.`);
    }
  }
  console.log(`Unpublished draft: ${existing.html_url}`);
}
