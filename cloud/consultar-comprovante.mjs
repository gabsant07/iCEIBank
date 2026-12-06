import { consulter } from './receipt.mjs';
import { lookup, getObject } from './aws.mjs';
export const handler = consulter({ lookup, getObject });
