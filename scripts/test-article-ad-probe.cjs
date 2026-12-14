// Run: node scripts/test-article-ad-probe.cjs [optional compiled JS export]
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');

const source = fs.readFileSync('app/src/main/java/com/Johnny/wcx/features/items/system/ArticleAdSignals.kt', 'utf8');
const paths = source.match(/val candidates = listOf\(([\s\S]*?)\n    \)/)[1]
  .match(/"[^"]+"/g).map(path => "'" + JSON.parse(path) + "'").join(',');
const js = source.match(/val pageScript by lazy \{\s+"""([\s\S]*?)"""/)[1]
  .replace(/var paths = \[.*?\];/, 'var paths = [' + paths + '];')
  .trim().replace(/^ {8}/gm, '');
if (process.argv[2]) assert.equal(js, fs.readFileSync(process.argv[2],'utf8'));

const template = 'https://wxa.wxs.qq.com/tmpl/qj/base_tmpl.html';
const request = 'https://mp.weixin.qq.com/mp/getappmsgext';
const frame = (src, selector, tagName) => ({
  getAttribute(k) { assert.equal(k,'src'); return src; },
  get contentWindow() { assert.fail('must not touch child frames'); },
  parentElement: {tagName},
  closest: name => name === selector
});
function probe({host='mp.weixin.qq.com', path='/s', frames=[], entries=[], child=false, noTiming=false}={}) {
  const window = {};
  window.top = child ? {} : window;
  if (!noTiming) window.performance = { getEntriesByType(type) { assert.equal(type,'resource'); return entries; } };
  const document = {
    get title() { assert.fail('must not read article title'); },
    querySelectorAll(selector) { assert.equal(selector,'iframe[src]'); return frames; }
  };
  const location = {host, pathname:path, protocol:'https:', href:'https://' + host + path + '?secret=PRIVATE'};
  return vm.runInNewContext(js,{window, document, location, URL});
}
const frames = [
  frame(template + '?PRIVATE', '', 'MPCPC'), frame(template,'','MPCPC'),
  frame(template,'.mpda_bottom_container'), frame(template,'.comment-ad-container'),
  frame(template + '.PRIVATE','', 'MPCPC'),
  frame(template.replace('.com/', '.com.evil.test/'), '', 'MPCPC')
];
const entries = [
  {name: template + '#PRIVATE', initiatorType:'iframe', startTime:2001},
  {name: request + '?secret=PRIVATE', initiatorType:'fetch', startTime:1201},
  {name: request, initiatorType:'xmlhttprequest', startTime:2201},
  {name: request + '/PRIVATE', initiatorType:'fetch', startTime:2001}
];
assert.equal(probe({frames,entries}), 'p1|d:body:qj|d:body:qj|d:footer:qj|d:comment:qj|t:qj:2|a:1:1|other-api');
for(const path of ['/s/token','/s/token/','/mp/appmsg/show']) assert.equal(probe({path}),'p1');
for(const path of ['/search','/__tmpl__/index','/s/token/more']) assert.equal(probe({path,frames}),'');
assert.equal(probe({host:'mp.weixin.qq.com.evil.test',frames}), '');
assert.equal(probe({child:true,frames}), '');
assert.equal(probe({noTiming:true}), 'p1|unavailable');
assert.equal(probe({entries:Array(300).fill(entries[1])}), 'p1|limited|a:1:1');
assert.equal(probe({entries:[{name: request,initiatorType:'img'}]}), 'p1');
assert.equal(probe({entries:[{name: 'https://PRIVATE@mp.weixin.qq.com/mp/getappmsgext',initiatorType:'fetch'}]}),'p1');
assert.equal(probe({entries:[{name:'https://example.com/?q=' + request,initiatorType:'fetch'}]}),'p1');
console.log('PASS: article-only JS; qj slots and resource timing, duplicate, redaction, truncated/unavailable and cross-origin cases.');
