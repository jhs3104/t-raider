// Pretendard를 npm 패키지에서 public/fonts로 복사한다(셀프 호스팅, CDN을 쓰지 않는다).
import { copyFileSync, mkdirSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const pkg = join(root, "node_modules", "pretendard", "dist");
const out = join(root, "public", "fonts");

mkdirSync(out, { recursive: true });
copyFileSync(join(pkg, "web", "variable", "woff2", "PretendardVariable.woff2"), join(out, "PretendardVariable.woff2"));
copyFileSync(join(pkg, "LICENSE.txt"), join(out, "Pretendard-LICENSE.txt"));
console.log("Pretendard copied to public/fonts");
