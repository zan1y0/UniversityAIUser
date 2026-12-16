import { chromium } from '@playwright/test';
import { mkdir } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';

const port=Number(process.argv[2]);
if(!Number.isInteger(port) || port<1024 || port>65535) throw new Error('非法隔离后端端口');
const backend=`http://127.0.0.1:${port}`;
const artifact=fileURLToPath(new URL('../../.local-data/global-search-real-acceptance/',import.meta.url));
await mkdir(artifact,{recursive:true});
const browser=await chromium.launch({channel:'msedge',headless:true});
try {
  for(const [name,width,height] of [['desktop',1280,900],['mobile',390,844]]) {
    const context=await browser.newContext({viewport:{width,height}});
    const csrf=await context.request.get(`${backend}/api/v1/session/csrf`);
    const token=(await csrf.json()).data.token;
    const login=await context.request.post(`${backend}/api/v1/auth/login`,{headers:{'X-CSRF-Token':token},data:{email:'student@example.test',password:'Local-Search-123456'}});
    if(!login.ok()) throw new Error(`隔离登录失败 ${login.status()} ${await login.text()}`);
    const page=await context.newPage();
    const seen=[];
    await page.route('**/api/v1/**',async route=>{
      const original=new URL(route.request().url());
      if(original.pathname==='/api/v1/events') {await route.abort();return;}
      seen.push(original.pathname);
      try {
        const response=await route.fetch({url:backend+original.pathname+original.search});
        await route.fulfill({response});
      } catch {await route.abort().catch(()=>{});}
    });
    await page.routeWebSocket('**/api/v1/ws*',socket=>socket.close());
    await page.goto('http://127.0.0.1:5207/search?q='+encodeURIComponent('北京大学'));
    await page.locator('.global-search-result').first().waitFor({timeout:20000});
    if(await page.locator('.global-search-result').count()<5) throw new Error('实际五类搜索结果不足');
    await page.evaluate(()=>window.scrollTo(0,0));
    await page.screenshot({path:artifact+`${name}.png`,fullPage:true,animations:'disabled'});
    for(const [type,text] of [['QUESTION','数据库真实选项'],['COURSE','数据库全链路课程正文'],['ARTICLE','数据库全链路文章正文'],['SCHOOL','北京大学'],['MAJOR','数据库全链路方向']]) {
      let result=page.locator('.global-search-result').filter({has:page.locator(`.result-type[data-type="${type}"]`)});
      if(type==='MAJOR') result=result.filter({hasText:'人工智能全链路专业'});
      await result.first().getByRole('link').click();
      await page.locator('.resource-card h1').waitFor({timeout:15000});
      const detail=await page.locator('.resource-card').innerText();
      if(!detail.includes(text)) throw new Error(`${type} 详情没有数据库内容：${detail}`);
      if(type==='SCHOOL' && await page.locator('.school-programs li').count()===0) throw new Error('学校详情没有读取实际专业目录');
      if(detail.includes('SECRET_ONLY_FOR_GRADING')) throw new Error('评分答案泄露');
      await page.getByRole('link',{name:'← 返回搜索结果'}).click();
      await page.locator('.global-search-result').first().waitFor();
    }
    if(await page.evaluate(()=>document.documentElement.scrollWidth>innerWidth)) throw new Error('页面横向溢出');
    if(seen.filter(path=>path==='/api/v1/global-search').length!==1) throw new Error('返回详情后没有复用搜索状态');
    console.log(`REAL_BROWSER_${name.toUpperCase()} search=PASS details=5/5 permissions=PASS returnState=PASS`);
    await page.unrouteAll({behavior:'ignoreErrors'});
    await context.close();
  }
} finally {await browser.close();}
