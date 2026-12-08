// 지도 조회 부하를 올릴 때 게시글 목록 조회가 함께 느려지는지 측정한다.
// 지도 조회는 RATE, 게시글 목록 조회는 POST_RATE로 요청한다.
import { login, options as baseOptions, scenario } from './lib/common.js';
import placeMap from './place-map.js';
import postList from './post-list.js';

const POST_RATE = Number(__ENV.POST_RATE || 5);

const thresholds = { ...baseOptions.thresholds };
for (const name of ['place-map', 'post-list']) {
  thresholds[`http_req_duration{name:${name}}`] = ['p(95)<500', 'p(99)<1000'];
  thresholds[`http_req_failed{name:${name}}`] = ['rate<0.005'];
  thresholds[`checks{scenario:${name}}`] = ['rate>0.995'];
}

export const options = {
  ...baseOptions,
  scenarios: {
    'place-map': { ...scenario(), exec: 'placeMapScenario' },
    'post-list': { ...scenario(POST_RATE), exec: 'postListScenario' },
  },
  thresholds,
};

export const setup = login;
export const placeMapScenario = placeMap;
export const postListScenario = postList;
