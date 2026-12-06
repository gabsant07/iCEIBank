import { DynamoDBClient, GetItemCommand, PutItemCommand } from '@aws-sdk/client-dynamodb';
import { S3Client, PutObjectCommand, GetObjectCommand } from '@aws-sdk/client-s3';
import { createHash } from 'node:crypto';

const endpoint = process.env.AWS_ENDPOINT_URL;
const options = { region: process.env.AWS_REGION ?? 'us-east-1', ...(endpoint ? { endpoint } : {}) };
const database = new DynamoDBClient(options);
const objects = new S3Client({ ...options, forcePathStyle: Boolean(endpoint) });
const TableName = process.env.RECEIPTS_TABLE ?? 'iceibank-comprovantes';
const Bucket = process.env.RECEIPTS_BUCKET ?? 'iceibank-comprovantes';

const encode = (item) => Object.fromEntries(Object.entries(item).map(([key, value]) =>
  [key, typeof value === 'number' ? { N: String(value) } : { S: String(value) }]));
const decode = (item) => item && Object.fromEntries(Object.entries(item).map(([key, value]) =>
  [key, 'N' in value ? Number(value.N) : value.S]));

export async function lookup(txId) {
  const result = await database.send(new GetItemCommand({ TableName, Key: { txId: { S: txId } }, ConsistentRead: true }));
  return decode(result.Item);
}

export async function getObject(Key) {
  const result = await objects.send(new GetObjectCommand({ Bucket, Key }));
  return result.Body.transformToString();
}

export async function putObject(Key, Body, hash) {
  try {
    await objects.send(new PutObjectCommand({ Bucket, Key, Body, ContentType: 'application/json', IfNoneMatch: '*' }));
  } catch (error) {
    if (error.$metadata?.httpStatusCode !== 412) throw error;
    const existing = await getObject(Key);
    if (createHash('sha256').update(existing).digest('hex') !== hash) throw new Error('Receipt collision');
  }
}

export async function putMetadata(item) {
  try {
    await database.send(new PutItemCommand({ TableName, Item: encode(item), ConditionExpression: 'attribute_not_exists(txId)' }));
  } catch (error) {
    if (error.name !== 'ConditionalCheckFailedException') throw error;
    if ((await lookup(item.txId))?.hash !== item.hash) throw new Error('Decision collision');
  }
}
