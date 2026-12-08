import { get, login } from './lib/common.js';

export { options } from './lib/common.js';

const SORT = __ENV.SORT || 'LATEST';

export const setup = login;

export default function (data) {
  get(`/posts/search?sortType=${SORT}&size=20`, 'post-list', data, (result) => result !== null);
}
