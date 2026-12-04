#!/usr/bin/env node
/* =============================================================================
 *  Browser end-to-end test for the REAL interface against the REAL backend.
 *
 *      BASE=http://localhost:8080 node tests/ui_e2e.js
 *
 *  Requires puppeteer (CI installs it) and a running backend with the sample
 *  data loaded. It drives the page exactly like a person would:
 *    log in -> read the balance -> deposit -> log out -> log in -> balance kept
 *    -> transfer -> log out -> log in -> both balances kept
 *  Exit code 0 = all checks passed.
 * ========================================================================== */
'use strict';

const puppeteer = require('puppeteer');

const BASE = process.env.BASE || 'http://localhost:8080';
const PW = process.env.DEMO_PASSWORD || 'Demo@1234';
const results = [];
function check(name, ok, detail) {
  results.push([ok, name, detail]);
  console.log((ok ? 'PASS ' : 'FAIL ') + name + (ok || detail === undefined ? '' : ' | ' + detail));
}
const sleep = (ms) => new Promise(r => setTimeout(r, ms));

(async () => {
  // CI containers need /dev/shm to be bypassed, otherwise Chrome crashes on launch.
  const browser = await puppeteer.launch({
    headless: 'new',
    args: ['--no-sandbox', '--disable-setuid-sandbox', '--disable-dev-shm-usage'],
  });
  const page = await browser.newPage();
  const pageErrors = [];
  page.on('pageerror', e => pageErrors.push(e.message));

  const text = (sel) => page.$eval(sel, el => el.textContent.trim()).catch(() => '');
  const money = (s) => parseFloat(String(s).replace(/[^0-9.-]/g, ''));

  async function login(user, pass) {
    await page.goto(BASE + '/', { waitUntil: 'networkidle2' });
    await page.waitForSelector('#username', { visible: true });
    await page.type('#username', user);
    await page.type('#password', pass);
    await Promise.all([page.click('#loginBtn'), page.waitForFunction(() => !document.getElementById('appView').classList.contains('hidden'), { timeout: 15000 })]);
  }
  async function logout() {
    await page.click('#logoutBtn');
    await page.waitForSelector('#loginView:not(.hidden)', { timeout: 10000 });
    await sleep(300);
  }
  async function openTab(name) {
    const buttons = await page.$$('#tabs button');
    for (const b of buttons) {
      const t = await b.evaluate(el => el.textContent.trim());
      if (t === name) { await b.click(); return; }
    }
    throw new Error('tab not found: ' + name);
  }
  async function accountBalance(number) {
    await openTab('Accounts');
    await page.waitForSelector('.acct', { timeout: 10000 });
    return page.$$eval('.acct', (els, want) => {
      for (const el of els) {
        if (el.dataset.account === want) return el.querySelector('.bal').textContent;
      }
      return null;
    }, number);
  }

  // ---------- login ----------
  await page.goto(BASE + '/', { waitUntil: 'networkidle2' });
  await page.type('#username', 'customer1');
  await page.type('#password', PW);
  await Promise.all([page.click('#loginBtn'), page.waitForSelector('#appView:not(.hidden)', { timeout: 15000 })]);
  check('login shows the application', !(await page.$eval('#appView', el => el.classList.contains('hidden'))));
  const who = await text('#who');
  check('header shows the logged-in user', /CUSTOMER/.test(who) && who.length > 0, who);

  // ---------- balances from the DB ----------
  await openTab('Accounts');
  await page.waitForSelector('.acct');
  const firstNumber = await page.$eval('.acct', el => el.dataset.account);
  const before = money(await accountBalance(firstNumber));
  check('account balance is rendered as a number', Number.isFinite(before), String(before));

  // ---------- deposit ----------
  await openTab('Deposit');
  await page.waitForSelector('#f_amount');
  await page.type('#f_amount', '10.10');
  await page.type('#f_desc', 'ui e2e deposit');
  await Promise.all([page.click('#submitBtn'), page.waitForFunction(() => {
    const m = document.getElementById('msg');
    return m && (m.textContent.includes('saved') || m.textContent.includes('recorded') || /error/i.test(m.textContent));
  }, { timeout: 20000 })]);
  const depMsg = await text('#msg');
  check('deposit reports success', /saved|recorded/i.test(depMsg), depMsg);
  await sleep(800);
  const afterDeposit = money(await accountBalance(firstNumber));
  check('balance increased by 10.10', Math.abs(afterDeposit - (before + 10.10)) < 0.005, `${before} -> ${afterDeposit}`);

  // ---------- logout / login: the reported bug ----------
  await logout();
  await login('customer1', PW);
  const afterRelogin = money(await accountBalance(firstNumber));
  check('balance survives logout + login (this was the bug)', Math.abs(afterRelogin - afterDeposit) < 0.005, `${afterDeposit} -> ${afterRelogin}`);

  // ---------- transfer ----------
  const accounts = await page.$$eval('.acct', els => els.map(e => e.dataset.account));
  check('customer has two accounts', accounts.length >= 2, accounts.join(','));
  const from = accounts[0], to = accounts[1];
  const balFrom = money(await accountBalance(from));
  const balTo = money(await accountBalance(to));
  await openTab('Transfer');
  await page.waitForSelector('#f_to');
  await page.type('#f_to', to);
  await page.type('#f_amount', '2.50');
  await Promise.all([page.click('#submitBtn'), page.waitForFunction(() => {
    const m = document.getElementById('msg');
    return m && (m.textContent.includes('committed') || /error|Insufficient/i.test(m.textContent));
  }, { timeout: 20000 })]);
  const trMsg = await text('#msg');
  check('transfer reports success', /committed/i.test(trMsg), trMsg);
  await sleep(800);
  const afterFrom = money(await accountBalance(from));
  const afterTo = money(await accountBalance(to));
  check('sender debited 2.50 in the UI', Math.abs(afterFrom - (balFrom - 2.50)) < 0.005, `${balFrom} -> ${afterFrom}`);
  check('receiver credited 2.50 in the UI', Math.abs(afterTo - (balTo + 2.50)) < 0.005, `${balTo} -> ${afterTo}`);

  await logout();
  await login('customer1', PW);
  const finalFrom = money(await accountBalance(from));
  const finalTo = money(await accountBalance(to));
  check('sender balance survives logout + login', Math.abs(finalFrom - afterFrom) < 0.005, `${afterFrom} -> ${finalFrom}`);
  check('receiver balance survives logout + login', Math.abs(finalTo - afterTo) < 0.005, `${afterTo} -> ${finalTo}`);

  // ---------- rejected operation must not move money ----------
  await openTab('Withdraw');
  await page.waitForSelector('#f_amount');
  await page.type('#f_amount', '99999999');
  await Promise.all([page.click('#submitBtn'), page.waitForFunction(() => {
    const m = document.getElementById('msg');
    return m && m.textContent.trim().length > 0 && !document.getElementById('submitBtn').disabled;
  }, { timeout: 20000 })]);
  const wMsg = await text('#msg');
  check('excessive withdrawal is refused', /Insufficient/i.test(wMsg), wMsg);
  const afterReject = money(await accountBalance(from));
  check('refused withdrawal did not change the balance', Math.abs(afterReject - finalFrom) < 0.005, `${finalFrom} -> ${afterReject}`);

  check('no uncaught JavaScript errors on the page', pageErrors.length === 0, pageErrors.join(' | '));

  await browser.close();
  const failed = results.filter(r => !r[0]);
  console.log('='.repeat(70));
  console.log(`${results.length} checks, ${results.length - failed.length} passed, ${failed.length} failed`);
  if (failed.length) {
    console.log('::error title=UI e2e failures::' + failed.map(f => f[1] + ' | ' + (f[2] || '')).join(' ;; ').slice(0, 3800));
    process.exit(1);
  }
  console.log('ALL UI CHECKS PASSED');
})().catch(e => {
  console.error(e);
  // one-line, annotation-safe description of a crash (e.g. Chrome could not start)
  const msg = String(e && e.message || e).split('\n').slice(0, 6).join(' / ').replace(/::/g, ':');
  console.log('::error title=UI e2e did not run::' + msg.slice(0, 1200));
  process.exit(2);
});
