import { generator } from './receipt.mjs';
import { lookup, putObject, putMetadata } from './aws.mjs';
export const handler = generator({ lookup, putObject, putMetadata });
