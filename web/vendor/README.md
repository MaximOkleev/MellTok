# MellTok web UI dependencies

These are upstream browser distributions bundled locally by Vite. Neither package was available on the public npm registry at integration time. No CDN is needed at runtime.

| Library | Pinned source | Files | Notices shipped with the site |
| --- | --- | --- | --- |
| Liquid Glass 1.4.1 | [b707f7e](https://github.com/millkivey/liquid-glass/tree/b707f7e5c877f9b871b76874a35d83ed52630fe9) | `dist/liquid-glass.mjs`, `dist/liquid-glass.d.ts` (renamed to `.d.mts` for ESM resolution) | [MIT, NOTICE and Apache 2.0](../public/licenses/liquid-glass/) |
| Apple Buttons 1.0.0 | [3bdd98f](https://github.com/millkivey/apple-buttons/tree/3bdd98f640b184a39f320cc5af713eb7ae3cf4aa) | `apple-buttons.js` | [MIT](../public/licenses/apple-buttons/LICENSE) |

When updating, copy the files unchanged, update the notices and revisions, then run `npm test` and `npm run build` from `web`. Check the player, menu, mode switch and keyboard input in all three appearance modes.
