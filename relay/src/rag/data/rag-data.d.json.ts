// Type of the generated rag-data.json (scripts/build-rag-data.ts), so typecheck does not parse the 3 MB file and
// works before it is built.
import type { RagData } from "../bundle.ts";
declare const data: RagData;
export default data;
