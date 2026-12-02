import exec from 'k6/execution';
import { CENTER, get, login } from './lib/common.js';

export { options } from './lib/common.js';

const LEVEL = __ENV.LEVEL || '6';
const TYPE = __ENV.TYPE || 'CAFE';
const OFFSETS = [-0.005, 0, 0.005];

export const setup = login;

export default function (data) {
  const i = exec.scenario.iterationInTest;
  const latitude = CENTER.lat + OFFSETS[i % 3];
  const longitude = CENTER.lng + OFFSETS[Math.floor(i / 3) % 3];

  get(
    `/main/places/search-location?latitude=${latitude}&longitude=${longitude}&level=${LEVEL}&type=${TYPE}`,
    'place-map',
    data,
    (result) => result.totalCount > 0,
  );
}
