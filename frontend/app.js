const root = document.documentElement;
const mediaTheme = matchMedia("(prefers-color-scheme: dark)");
const accentInputs=document.querySelectorAll('input[name="accent"]');
const displayInputs=document.querySelectorAll('input[name="display"]');
function applyTheme(){
  const accent=document.querySelector('input[name="accent"]:checked').value;
  const display=document.querySelector('input[name="display"]:checked').value;
  root.dataset.accent=accent;
  root.dataset.display=display;
  root.dataset.mode=display==="system"?(mediaTheme.matches?"dark":"light"):display;
  try { localStorage.setItem("arc-appearance",JSON.stringify({accent,display})); } catch {}
}
for(const input of [...accentInputs,...displayInputs]){
  const saved=input.name==="accent"?root.dataset.accent:root.dataset.display;
  if(input.value===saved)input.checked=true;
  input.onchange=applyTheme;
}
applyTheme();
mediaTheme.addEventListener("change",applyTheme);

const appearance = document.querySelector(".appearance");
document.addEventListener("click", event => {
  if (!appearance.contains(event.target)) appearance.open = false;
});
document.addEventListener("keydown", event => {
  if (event.key === "Escape" && appearance.open) {
    appearance.open = false;
    appearance.querySelector("summary").focus();
  }
});

const content = document.querySelector("#content");
const status = document.querySelector("#status");
const nav = document.querySelector("#workspace-nav");
let token = sessionStorage.getItem("arc-token") || "";
let user, course, topic, question;
const conversations = new Map();
let attempt = sessionStorage.getItem("arc-attempt") || null;
function clearAttempt() {
  attempt = null; question = null;
  sessionStorage.removeItem("arc-attempt");
  nav.querySelector('a[href="#quiz"]')?.remove();
}
function clearSession() {
  token = ""; user = null; course = null; topic = null;
  conversations.clear(); clearAttempt(); sessionStorage.removeItem("arc-token");
}
let quizFilter = "recent";
let statusTimer;
function notice(message) {
  clearTimeout(statusTimer);
  const dialog=document.querySelector("dialog[open]");
  const area=dialog ? (dialog.querySelector(".modal-status") || dialog.appendChild(el("p",null,"modal-status"))) : status;
  area.textContent = message;
  area.getAnimations().forEach(animation => animation.cancel());
  if (!message) return;
  if (!matchMedia("(prefers-reduced-motion: reduce)").matches)
    area.animate([0,-3,3,-2,0].map(x=>({transform:"translateX("+x+"px)"})),{duration:230});
  statusTimer=setTimeout(()=>{
    const fade=area.animate([{opacity:1},{opacity:0}],{duration:200});
    fade.onfinish=()=>{area.textContent="";};
  },6400);
}
let revision = 0;
let afterLogin = "courses";
const el = (tag, text, className) => {
  const node = document.createElement(tag);
  if (text != null) node.textContent = text;
  if (className) node.className = className;
  return node;
};
function button(label, run, parent = content) {
  const b = el("button", label, "btn");
  b.type = "button";
  b.onclick = async () => {
    b.disabled = true;
    status.textContent = "";
    try { await run(); } catch (error) { notice(error.message); }
    finally { b.disabled = false; }
  };
  parent.append(b);
  return b;
}
async function api(path, data, raw, signal) {
  if (location.protocol === "file:") throw Error("Open Arc through the Java server to connect to your account.");
  const params = new URLSearchParams(data || {});
  if (token) params.set("token", token);
  const post = data !== undefined;
  const [endpoint, query] = path.split("?");
  for (const [key, value] of new URLSearchParams(query)) params.set(key, value);
  let url = "/api/" + endpoint;
  const options = {method: post ? "POST" : "GET", signal};
  if (raw !== undefined || !post) {
    url += "?" + params;
    if (raw !== undefined) options.body = raw;
  } else options.body = params;
  let response;
  try { response = await fetch(url, options); }
  catch { throw Error("Could not reach Arc. Check your connection and try again."); }
  let result;
  try { result = await response.json(); }
  catch { throw Error("The server returned an unexpected response. Check that the Java API is running."); }
  if (response.status === 401) {
    clearSession();
    location.hash = "login";
  }
  if (!response.ok) {
    if(response.status===503 && ["chat","flashcards/set","plans/create"].includes(endpoint)){
      const message=result.error||"";
      if(/unavailable|quota|credit|configured|provider|limit|key|overload/i.test(message))
        throw Error("Demo AI is unavailable. Its credits may have run out. Please try again later.");
    }
    const error = Error(result.error || "Request failed (" + response.status + ").");
    error.status = response.status; throw error;
  }
  return result;
}
function field(form, label, name, type = "text", options) {
  const wrap = el("label", label);
  const input = el(options ? "select" : type === "textarea" ? "textarea" : "input");
  input.name = name;
  if (input.tagName === "INPUT") input.type = type;
  if (options) for (const [value, text] of options) {
    const option = el("option", text); option.value = value; input.append(option);
  }
  input.required = true;
  wrap.append(input); form.append(wrap);
  return input;
}
function form(title, setup, label, submit) {
  const f = el("form", null, "panel");
  f.append(el("h2", title));
  setup(f);
  const b = el("button", label, "btn"); b.type = "submit"; f.append(b);
  f.onsubmit = async event => {
    event.preventDefault(); if (b.disabled) return;
    b.disabled = true; status.textContent = "";
    try { await submit(Object.fromEntries(new FormData(f)), f); }
    catch (error) { notice(error.message); }
    finally { b.disabled = false; }
  };
  content.append(f); return f;
}
function go(page) { location.hash = page; }
function redirect(page) {
  history.replaceState(null,"","#"+page);
  return render();
}
function panel(title, text) {
  const p = el("article", null, "panel");
  p.append(el("h2", title));
  if (text) p.append(el("p", text));
  content.append(p); return p;
}
function modal(title,kind="") {
  const d=el("dialog",null,"study-modal "+kind);
  const close=button("×",()=>d.close(),d);close.className="close-study";close.setAttribute("aria-label","Close");
  d.append(el("h2",title));
  const alert=el("p",null,"modal-status");alert.setAttribute("role","status");d.append(alert);
  document.body.append(d);d.onclose=()=>d.remove();d.showModal();return d;
}
const durationNumber = new Intl.NumberFormat("en", {maximumFractionDigits: 2});
function studyDuration(minutes) {
  const short = minutes < 60;
  const value = short ? minutes : minutes / 60;
  const unit = short ? "minute" : "hour";
  return durationNumber.format(value) + " " + unit + (value === 1 ? "" : "s");
}
function formatGuidanceDurations(text) {
  const duration = /(?<![\w.])(?:(\d*\.?\d+)\s*(hours?|hrs?|h|minutes?|mins?)?\s*(?:–|-|\bto\b)\s*)?(\d*\.?\d+)[\s-]*(hours?|hrs?|h|minutes?|mins?)\b/gi;
  const minutes = (number, unit) => Number(number) * (/^h/i.test(unit) ? 60 : 1);
  return text.replace(duration, (_, first, firstUnit, last, unit) => {
    const end = studyDuration(minutes(last, unit));
    return first === undefined ? end : studyDuration(minutes(first, firstUnit || unit)) + "–" + end;
  });
}
function creationDate(value){
  if(!value)return "Creation date unavailable";
  const date=new Date(value+"T00:00:00Z");
  return "Created "+date.toLocaleDateString("en-GB",{day:"numeric",month:"long",year:"numeric",timeZone:"UTC"});
}
function sectionBox(title) {
  const heading=el("h2",title,"section-heading"), box=el("section",null,"panel topic-box");
  content.append(heading,box);return box;
}
// Existing AI-generated decks can contain TeX even when the lecture uses Unicode.
const logicSymbols = Object.freeze({
  rightarrow:"→", to:"→", longrightarrow:"→", implies:"⇒", Rightarrow:"⇒",
  leftarrow:"←", leftrightarrow:"↔", longleftrightarrow:"↔", iff:"⇔", Leftrightarrow:"⇔",
  neg:"¬", lnot:"¬", land:"∧", wedge:"∧", lor:"∨", vee:"∨", oplus:"⊕",
  equiv:"≡", models:"⊨", vdash:"⊢", forall:"∀", exists:"∃", in:"∈",
  top:"⊤", bot:"⊥", ne:"≠", neq:"≠", leq:"≤", geq:"≥"
});
function studyText(text) {
  return text.replace(/\$\$([\s\S]*?)\$\$|\\\(([\s\S]*?)\\\)|\\\[([\s\S]*?)\\\]|\$(?!\s)([^$\n]+?)(?<!\s)\$/g,
    (_, block, inline, display, single) => block ?? inline ?? display ?? single)
    .replace(/\\([A-Za-z]+)/g,(command,name)=>Object.hasOwn(logicSymbols,name)?logicSymbols[name]:command);
}
function studyCards(cards,number) {
  const d=modal("Set "+number,"flash-window");let index=0, flipped=false;
  const face=el("button",null,"study-face"),count=el("p",null,"note"),actions=el("div",null,"actions");
  d.append(count,face,actions);
  const prev=el("button","Previous","btn"),next=el("button","Next","btn");
  actions.className="deck-controls";actions.append(prev);
  button("Finish",()=>dismissStudy(d),actions);actions.append(next);
  function draw(){
    count.textContent="Card "+(index+1)+" of "+cards.length+" · "+index+" completed · "+(cards.length-index)+" remaining";
    face.textContent=studyText(flipped?cards[index].back:cards[index].front);
    face.setAttribute("aria-label",(flipped?"Answer: ":"Question: ")+face.textContent+". Flip card");
    prev.disabled=index===0;next.disabled=index===cards.length-1;
  }
  function move(delta){
    index+=delta;flipped=false;draw();
    if(!matchMedia("(prefers-reduced-motion: reduce)").matches)
      face.animate([{opacity:.4,transform:"translateX("+delta*12+"px)"},{opacity:1,transform:"none"}],{duration:180});
  }
  prev.onclick=()=>move(-1);next.onclick=()=>move(1);
  face.onclick=()=>{flipped=!flipped;draw();if(!matchMedia("(prefers-reduced-motion: reduce)").matches)
    face.animate([{transform:"rotateY(85deg)"},{transform:"rotateY(0)"}],{duration:220});};draw();
}
async function dismissStudy(dialog){
  if(!matchMedia("(prefers-reduced-motion: reduce)").matches)
    await dialog.animate([{opacity:1},{opacity:0,transform:"scale(.98)"}],{duration:140}).finished;
  dialog.close();
}
function reviewQuiz(q,r) {
  const d=modal(q.title,"quiz-window");
  d.append(el("strong",(r.readinessPercent??r.percent)+"%","review-score"),
    el("p",(r.readinessPercent!=null?"Topic preparedness · ":"")+r.correct+" of "+r.answered+" correct","review-summary"));
  const list=el("div",null,"review-list");d.append(list);
  for(const [index,item] of (r.review||[]).entries()){
    const row=el("article",null,"review-item "+(item.correct?"correct":"incorrect"));
    row.append(el("small","Question "+(index+1)+" · "+(item.correct?"Correct":"Incorrect")),el("h3",studyText(item.prompt)),el("p","Your answer: "+studyText(item.selected)));
    if(!item.correct)row.append(el("p","Correct answer: "+studyText(item.answer)));list.append(row);
  }
}
function takeQuiz(q) {
  const d=modal(q.title,"quiz-window"),body=el("div");d.classList.add("quiz-intro");d.append(body);
  const answers=Array(q.length).fill(-1);let id,index=0,locked=false;
  d.addEventListener("close",()=>{if(id)api("attempt/close",{attemptId:id}).catch(()=>{});},{once:true});
  body.append(el("p",quizCaption(q)));
  button("Start quiz",async()=>{
    id=(await api("attempt/start",{quizId:q.id})).attemptId;
    if(!d.open){await api("attempt/close",{attemptId:id});return;}await move(0,-1);
  },body);
  async function move(target,previous){
    if(locked)return;locked=true;body.inert=true;
    try{
      const current=await api("attempt/step",{attemptId:id,index:target,previous,choice:answers[previous]??-1});
      if(!d.open)return;d.classList.remove("quiz-intro");index=target;body.replaceChildren();
      body.append(el("p","Question "+(index+1)+" of "+q.length,"note"),el("h3",studyText(current.prompt)));
      const group=el("fieldset");group.append(el("legend","Choose one answer"));body.append(group);
      const actions=el("div",null,"quiz-controls");body.append(actions);
      const prev=button("Previous",()=>move(index-1,answers[index]>=0?index:-1),actions);prev.hidden=index===0;
      const finish=button("Finish quiz",async()=>{
        if(locked)return;locked=true;
        try{await api("attempt/finish",{attemptId:id,index,choice:answers[index]});id=null;await dismissStudy(d);await render();}
        finally{locked=false;}
      },actions);finish.hidden=answers.includes(-1);
      const next=button("Next",()=>{
        if(answers[index]<0){notice("Choose an answer before continuing.");return;}
        return move(index+1,index);
      },actions);next.hidden=index===q.length-1;
      current.options.forEach((option,i)=>{
        const label=el("label",null,"option"),radio=el("input");radio.type="radio";radio.name="option";
        radio.checked=answers[index]===i;radio.onchange=()=>{answers[index]=i;finish.hidden=answers.includes(-1);};
        label.append(radio,document.createTextNode(studyText(option)));group.append(label);
      });
      if(!matchMedia("(prefers-reduced-motion: reduce)").matches)
        body.animate([{opacity:0,transform:"translateX("+((previous>target?-1:1)*10)+"px)"},{opacity:1,transform:"none"}],{duration:180});
    }finally{locked=false;body.inert=false;}
  }
}
function createQuizDialog(topics,teacher){
  if(!topics.length){notice("Create a topic and upload readable notes first.");return;}
  const d=modal("Create quiz");
  const f=form("Quiz details",f=>{
    field(f,"Topic","topicId","text",topics.map(t=>[t.id,t.label||t.name]));
    field(f,"Quiz title","title").maxLength=120;
    field(f,"Difficulty","mode","text",[["EASY","Low"],["MEDIUM","Medium"],["HARD","High"],["DYNAMIC","Dynamic"]]);
    const n=field(f,"Questions","length","number");n.min=1;n.max=25;n.value=5;
    f.append(el("p","Questions are generated from this topic’s uploaded notes when you create the quiz.","note"));
  },"Create quiz",async data=>{
    const q=await api("quizzes/create",data);d.close();
    if(teacher){
      const decision=modal("Quiz saved as draft");
      decision.append(el("p",q.title));
      button("Keep draft",()=>decision.close(),decision);
      button("Publish",async()=>{await api("quizzes/publish",{quizId:q.id});decision.close();},decision);
      decision.addEventListener("close",()=>{quizFilter="recent";refresh();},{once:true});
    }else await render();
  });f.querySelector("h2").remove();d.append(f);
}
function quizCaption(q) {
  return q.mode[0]+q.mode.slice(1).toLowerCase()+" · "+q.length+(q.length===1?" question":" questions")+" · "+(q.published?"Published":"Draft");
}
function showResult(result) {
  const p = panel("Quiz result", result.percent + "%" + (result.grade ? " · Grade " + result.grade : ""));
  if(result.readinessPercent != null) p.append(el("p","Readiness "+result.readinessPercent+"%"));
  if(result.feedback) p.append(el("p",result.feedback));
  p.append(el("p", result.correct + " correct from " + result.answered + " answered"));
  p.append(el("p", result.earned + " / " + result.possible + " points"));
}
function table(rows) {
  if (!rows.length) { content.append(el("p","No results yet.")); return; }
  const wrap = el("div",null,"table-wrap"), t = el("table"), head = el("tr");
  const keys = Object.keys(rows[0]);
  for (const key of keys) head.append(el("th",key));
  t.append(head);
  for (const row of rows) {
    const tr = el("tr");
    for (const key of keys) tr.append(el("td",typeof row[key] === "object" ? JSON.stringify(row[key]) : row[key]));
    t.append(tr);
  }
  wrap.append(t); content.append(wrap);
}
let lastPage;
async function render() {
  const version = ++revision;
  const page = location.hash.slice(1) || "home";
  const screen=document.querySelector(page==="home" ? "#home" : "#workspace");
  for(const view of document.querySelectorAll(".screen")) view.style.display=view===screen?"block":"none";
  if(lastPage!==page){
    window.scrollTo({top:0,behavior:"instant"});
    if(!matchMedia("(prefers-reduced-motion: reduce)").matches)
      screen.animate([{opacity:.45},{opacity:1}],{duration:180,easing:"ease-out"});
    lastPage=page;
  }
  updateAccount();
  if(token && !user){
    const identity=await api("me");
    if(version!==revision)return;
    user=identity; updateAccount();
  }
  if(user && page==="login")return redirect("courses");
  if (page === "home") { document.title="Arc Learning"; return; }
  document.querySelector("#workspace").style.display = "block";
  content.before(nav); content.replaceChildren(); nav.replaceChildren(); status.textContent = "";
  const title = el("h1", page.replaceAll("-", " "));
  content.append(title); title.tabIndex = -1; title.focus({preventScroll:true});
  document.title = title.textContent + " · Arc Learning";
  const link = (label, target) => { const a = el("a",label,"btn alt"); a.href="#"+target; nav.append(a); };

  if (page === "about") { title.textContent="About"; document.title="About · Arc Learning"; content.append(el("p","Arc Learning helps students catch up on missed lectures and practise at their own pace. Teachers share course notes and quizzes. Learners can turn those notes into flashcards, build a weekly study plan, and ask Arc I to explain a difficult idea.","about-copy")); return; }
  const gated = !token && !["login","register","verify"].includes(page);
  if (gated || ["login","register","verify"].includes(page)) {
    if(gated) afterLogin=page;
    if ((gated || page==="login") && afterLogin==="chat") notice("Please sign in to use the AI Tutor.");
    const signup = !gated && page !== "login";
    title.textContent = signup ? "Create a personal account" : "Sign in";
    form(signup ? "Start learning" : "Welcome back", f => {
      if (signup) field(f,"Name","name");
      const email = field(f,"Email","email","email");
      email.autocomplete = "email";
      const password = field(f,"Password","password","password");
      password.autocomplete = signup ? "new-password" : "current-password";
      if (!signup) {
        const accounts = el("div", null, "actions");
        accounts.setAttribute("role", "group");
        accounts.setAttribute("aria-label", "Demo accounts");
        for (const address of ["student@demo.edu", "teacher@demo.edu"]) {
          const demo = button(address, () => {
            email.value = address;
            password.value = "HelixDemo42";
          }, accounts);
          demo.classList.add("alt");
        }
        f.append(accounts);
      }
      if (signup) field(f,"Confirm password","confirm","password").autocomplete="new-password";
    }, signup ? "Create account" : "Sign in", async data => {
      if (signup) {
        if (data.password !== data.confirm) throw Error("Passwords must match.");
        delete data.confirm; await api("register",data);
      }
      const identity = await api("login",data);
      clearSession(); token=identity.token; user=identity; sessionStorage.setItem("arc-token",token);
      const target=user.accountType!=="TEACHER_ORG" && ["chat","prediction"].includes(afterLogin)?afterLogin:"courses";
      afterLogin="courses";await redirect(target);
    });
    link(signup ? "Sign in" : "Create personal account",signup ? "login" : "register");
    if (signup) content.append(el("p","Organisation accounts are provided by your organisation."));
    return;
  }
  if (!user) user = await api("me");
  if (version !== revision) return;
  const teacher = user.accountType === "TEACHER_ORG";
  const dashboard = ["courses","student","teacher","prediction","chat"].includes(page) || teacher && page==="quizzes";
  if (dashboard) {
    title.textContent = "Dashboard";
    title.after(nav);
    const tabs = teacher ? [["Courses","courses"],["Quizzes","quizzes"]] :
      [["Courses","courses"],["Study planner","prediction"],["AI Tutor","chat"]];
    for (const [label,target] of tabs) {
      link(label,target);
      if (target === page || target==="courses" && ["teacher","student"].includes(page))
        nav.lastChild.setAttribute("aria-current","page");
    }
  } else if (["topics","materials","cards","editor"].includes(page)) {
    link("‹ Courses","courses");
    if (course && page!=="topics") link("‹ Topics","topics");
  }
  async function get(path, params) {
    const data = await api(path + (params ? "?" + new URLSearchParams(params) : ""));
    return version === revision ? data : null;
  }
  if (["courses","teacher","student"].includes(page)) {
    title.textContent = "Dashboard";

    const rows=await get("courses");
    if(!rows)return;
    const controls=el("div",null,"course-heading");
    controls.append(el("h2","Manage courses"));content.append(controls);
    if(user.canCreateCourse){
      const add=button("+ Add course",()=>{
        if(rows.length>=6){
          notice("The maximum course limit is 6. Please delete a course first to add another one.");
          if(!matchMedia("(prefers-reduced-motion: reduce)").matches)
            add.animate([0,-4,4,-3,3,0].map(x=>({transform:"translateX("+x+"px)"})),{duration:240});
          return;
        }
        const d=el("dialog",null,"study-modal");
        const f=form("New course",f=>field(f,"Course name","name"),"Add course",async data=>{
          await api("courses/create",data);d.close();await render();
        });
        button("Cancel",()=>d.close(),f);d.append(f);document.body.append(d);
        d.onclose=()=>d.remove();d.showModal();
      },controls);
    }else content.append(el("p","Only teachers can add courses for student accounts."));
    if(!rows.length)panel("Your courses","No courses available yet.");
    for(const c of rows){
      const card=panel(c.name);card.classList.add("course-card");
      const actions=el("div",null,"actions");card.append(actions);
      button("Open course",()=>{course=c;topic=null;go("topics");},actions);
      actions.append(el("span",c.topicCount+(c.topicCount===1?" topic":" topics")));
      if(c.canEdit)button("🗑 Delete course",async()=>{
        if(!confirm("Delete "+c.name+" from the workspace?"))return;
        await api("courses/delete",{courseId:c.id});
        if(course?.id===c.id){course=null;topic=null;}
        await render();
      },card).classList.add("danger");
      card.append(el("small",creationDate(c.createdOn),"note"));
    }
    return;
  }
  if (page==="results") {
    if(attempt) button("Latest attempt",async()=>showResult(await get("attempt/result",{attemptId:attempt})));
    const rows=await get("progress"); if(rows)table(rows); return;
  }
  if(page==="quiz" && attempt){await nextQuestion();return;}
  if(page==="chat"){
    if(user.accountType==="TEACHER_ORG"){go("courses");return;}
    const courses=await get("courses");if(!courses)return;
    if(!courses.length){panel("AI Tutor","Add a course with study material to start chatting.");return;}
    course=courses.find(c=>c.id===course?.id)||courses[0];
    const picker=panel("Tutor sources");
    const choice=field(picker,"Course","course","text",courses.map(c=>[c.id,c.name]));
    choice.value=course.id;
    choice.onchange=()=>{course=courses.find(c=>String(c.id)===choice.value);topic=null;refresh();};
    const topics=await get("topics",{courseId:course.id});if(!topics)return;
    topic=topics.find(t=>t.id===topic?.id)||null;
    const scope=field(picker,"Use material from","topic","text",[["","All course topics"],...topics.map(t=>[t.id,t.name])]);
    scope.value=topic?.id||"";
    scope.onchange=()=>{topic=topics.find(t=>String(t.id)===scope.value)||null;refresh();};
  }
  if (teacher && page==="quizzes") {
    const courses=await get("courses"); if(!courses)return;
    button("+ Create quiz",async()=>{
      const groups=await Promise.all(courses.map(async c=>(await get("topics",{courseId:c.id})||[])
        .map(t=>({...t,label:c.name+" / "+t.name}))));
      if(version===revision)createQuizDialog(groups.flat(),true);
    });
    const lists=await Promise.all(courses.map(c=>get("quizzes",{courseId:c.id})));
    if(version!==revision)return;
    const filters=el("div",null,"actions");content.append(filters);
    for(const [key,label] of [["recent","All"],["draft","Drafts"],["published","Published"]]){
      const b=button(label,()=>{quizFilter=key;return render();},filters);
      b.setAttribute("aria-pressed",String(quizFilter===key));
    }
    const rows=lists.flat().sort((a,b)=>b.id-a.id).filter(q=>quizFilter==="recent" || q.published===(quizFilter==="published"));
    if(!rows.length)panel("No quizzes in this view");
    for(const q of rows){
      const card=panel(q.title,quizCaption(q));card.classList.add("quiz-row");
      const actions=el("div",null,"actions");card.append(actions);
      button("🗑 Delete quiz",async()=>{
        if(!confirm("Delete "+q.title+" and its results?"))return;
        await api("quizzes/delete",{quizId:q.id});await render();
      },actions).classList.add("danger");
      if(q.published)button("Class results",async()=>{
        const rows=await get("teacher/results",{quizId:q.id});if(!rows)return;
        const d=el("dialog",null,"study-modal");const body=el("div");d.append(el("h2",q.title),body);
        if(!rows.length)body.append(el("p","No completed attempts yet."));
        for(const r of rows)body.append(el("p",r.studentName+" · "+(r.readinessPercent!=null?r.readinessPercent+"% prepared":r.percent+"%")));
        button("Close",()=>d.close(),d);document.body.append(d);d.onclose=()=>d.remove();d.showModal();
      },actions);
      else button("Publish",async()=>{await api("quizzes/publish",{quizId:q.id});await render();},actions);
    }
    return;
  }
  if(page==="prediction"){
    const plans=await get("plans");if(!plans)return;
    form("Create a study plan",f=>{
      field(f,"Plan title","title").maxLength=120;
      const h=field(f,"Study hours per week","hours","number");h.min=.25;h.step=.25;h.max=168;
    },"Create plan",async d=>{await api("plans/create",d);await render();});
    for(const plan of plans){
      const card=panel(plan.title,studyDuration(plan.minutes)+" per week");
      button("Delete plan",async()=>{
        if(!confirm("Delete "+plan.title+"?"))return;
        await api("plans/delete",{planId:plan.id});await render();
      },card).classList.add("danger");
      const week=el("div",null,"week-grid");card.append(week);
      ["Monday","Tuesday","Wednesday","Thursday","Friday","Saturday","Sunday"].forEach((day,index)=>{
        const column=el("section");column.append(el("strong",day));
        const sessions=plan.sessions.filter(s=>s.day===index);
        if(sessions.length>1){
          const total=sessions.reduce((sum,session)=>sum+session.minutes,0);
          column.append(el("p",studyDuration(total)+" total"));
        }
        for(const s of sessions)column.append(el("p",s.course+" · "+studyDuration(s.minutes)));
        if(!sessions.length)column.append(el("p","Rest"));
        week.append(column);
      });
      const notes=el("details");notes.append(el("summary","Study guidance"),el("p",formatGuidanceDurations(plan.guidance)));card.append(notes);
    }
    return;
  }
  if(!course)return redirect("courses");
  content.append(el("p",course.name,"kicker"));
  if(page==="topics"){
    title.textContent="Topics";
    if(course.canEdit)form("New topic",f=>field(f,"Topic name","name"),"Create",async d=>{await api("topics/create",{...d,courseId:course.id});await render();});
    const rows=await get("topics",{courseId:course.id});if(!rows)return;
    if(!rows.length)panel("Topics","No topics yet.");
    const quizzes=await get("quizzes",{courseId:course.id});if(!quizzes)return;
    for(const t of rows){
      const card=panel(t.name);card.classList.add("course-card","topic-card");
      const actions=el("div",null,"actions");card.append(actions);
      button("Open topic",()=>{topic=t;go("materials");},actions);
      const count=quizzes.filter(q=>q.topicId===t.id).length;
      actions.append(el("span",count+(count===1?" quiz":" quizzes")));
      if(course.canEdit)button("🗑 Delete topic",async()=>{
        if(!confirm("Remove "+t.name+" and its study activities?"))return;
        await api("topics/delete",{topicId:t.id});if(topic?.id===t.id)topic=null;await render();
      },card).classList.add("danger");
      card.append(el("small",creationDate(t.createdOn),"note"));
    }
  } else if(["quizzes","editor","quiz","class-results"].includes(page)){
    go(teacher?"quizzes":topic?"materials":"topics");
  }else if(page==="chat"){
    const shell=panel("Arc I");shell.classList.add("chat-shell");
    const robot=el("img",null,"arc-avatar");robot.src="/robot.svg";robot.alt="";shell.querySelector("h2").prepend(robot);
    const messages=el("div",null,"chat-log");messages.setAttribute("role","log");shell.append(messages);
    function bubble(text,mine){
      const message=el("p",mine?text:studyText(text),"chat-bubble"+(mine?" mine":""));messages.append(message);
      messages.scrollTop=messages.scrollHeight;return message;
    }
    const channel=user.email+"/"+course.id+"/"+(topic?.id||0);
    const history=conversations.get(channel)||[];conversations.set(channel,history);
    if(!history.length)bubble("What would you like to understand about "+(topic?.name||course.name)+"?",false);
    for(const line of history)bubble(line.text,line.mine);
    const composer=form("Message Arc I",f=>{
      const input=field(f,"Message","message","textarea");input.rows=2;
      input.placeholder="Ask Arc I about your course…";
      input.onkeydown=e=>{
        if(e.key==="Enter" && !e.shiftKey && !e.isComposing){e.preventDefault();if(input.value.trim())f.requestSubmit();}
      };
    },"Send",async(d,f)=>{
      if(!d.message.trim())return;
      bubble(d.message,true);history.push({text:d.message,mine:true});f.reset();
      const reply=bubble("Arc I is thinking…",false);
      const controller=new AbortController();
      const deadline=setTimeout(()=>controller.abort(),15000);
      try {
        const r=await api("chat",{...d,courseId:course.id,...(topic?{topicId:topic.id}:{})},undefined,controller.signal);
        reply.textContent=studyText(r.reply);
        if(!matchMedia("(prefers-reduced-motion: reduce)").matches)
          reply.animate([{opacity:.25,transform:"translateY(4px)"},{opacity:1,transform:"none"}],{duration:260});history.push({text:r.reply,mine:false});messages.scrollTop=messages.scrollHeight;
      } catch(error) {
        if(controller.signal.aborted || error.status===504){
          reply.remove();notice("The server is busy. Please try again.");
        } else {
          reply.remove();
          throw error;
        }
      } finally { clearTimeout(deadline); }
    });
    composer.querySelector("h2").remove();composer.className="chat-composer";shell.append(composer);
  }else{
    if(!topic)return redirect("topics");
    title.textContent=topic.name;
    const notes=sectionBox("Add notes");
    if(course.canEdit){
      const f=form("Upload notes",f=>{
        f.append(el("p","Accepted files: TXT, DOCX, PPTX, PDF and MP4. Up to 10 MB.","note"));
        const input=field(f,"Choose a file","file","file");input.accept=".txt,.docx,.pptx,.pdf,.mp4";
        input.classList.add("file-input");
        const picker=el("span",null,"file-picker"), caption=el("span","No file chosen","note");
        const icon=el("span","📁","folder-icon");icon.setAttribute("aria-hidden","true");
        picker.append(caption,icon);input.parentNode.append(picker);
        input.onchange=()=>{
          if(input.files[0] && !/\.(txt|docx|pptx|pdf|mp4)$/i.test(input.files[0].name)){
            input.value="";notice("Choose one of the accepted file types.");
            if(!matchMedia("(prefers-reduced-motion: reduce)").matches)
              f.querySelector(".note").animate([{opacity:.35},{opacity:1}],{duration:300,iterations:2});
          }
          caption.textContent=input.files[0]?.name || "No file chosen";
        };
      },"Upload",async(_,f)=>{
        const file=f.elements.file.files[0], r=await api("upload",{topicId:topic.id,filename:file.name},file);
        await render();if(r.status!=="OK")notice("This file has no readable lesson text. Try a text-based export.");else if(r.generation==="UNAVAILABLE")notice("Your notes were saved. Demo AI is unavailable; credits may be exhausted.");
      });f.querySelector("h2").remove();notes.append(f);
    const docs=await get("documents",{topicId:topic.id});if(!docs)return;
    if(!docs.length)notes.append(el("p","No files uploaded yet.","note"));
    for(const doc of docs){
      const row=el("div",null,"upload-entry");notes.append(row);
      row.append(el("span",doc.filename,"note"));
      const remove=button("×",async()=>{
        if(!confirm("Remove "+doc.filename+"? Existing quizzes and saved flashcard sets will be kept. Future quizzes will use the remaining notes."))return;
        await api("documents/delete",{documentId:doc.id});await render();
      },row);
      remove.className="remove-upload";remove.setAttribute("aria-label","Remove "+doc.filename);remove.title="Remove file";
    }
    for(const doc of docs)if(doc.status==="NO_TEXT" && /\.(pdf|mp4)$/i.test(doc.filename) && course.canEdit){
      const label=/pdf$/i.test(doc.filename)?"Source text":"Transcript";
      notes.append(form(label+" for "+doc.filename,f=>field(f,label,"text","textarea"),"Save text",async data=>{
        const r=await api("documents/transcript",{documentId:doc.id},new Blob([data.text]));await render();
        if(r.generation==="UNAVAILABLE")notice("Text saved. Demo AI is unavailable; credits may be exhausted.");
      }));
    }
    }else notes.append(el("p","Only teachers can add notes and documents to this course."));
    if(teacher)return;
    const cards=await get("flashcards",{topicId:topic.id});if(!cards)return;
    const decks=sectionBox("Flashcards");
    button("+ Generate flashcard set",async()=>{await api("flashcards/set",{topicId:topic.id});await render();},decks);
    for(let i=1;i<=5;i++){
      const set=cards.filter(c=>c.setNumber===i);
      if(set.length)button("Set "+i,()=>studyCards(set,i),decks);
    }
    const box=sectionBox("Quizzes");
    if(user.accountType==="STUDENT_PERSONAL")button("+ Create quiz",()=>createQuizDialog([topic],false),box);
    const quizzes=await get("quizzes",{courseId:course.id});if(!quizzes)return;
    const results=await get("progress");if(!results)return;
    const visible=quizzes.filter(q=>q.topicId===topic.id).reverse();
    if(!visible.length)box.append(el("p","No quizzes available for this topic."));
    for(const q of visible){
      const row=el("article",null,"topic-quiz");box.append(row);
      const latest=results.filter(r=>r.quizId===q.id).pop();
      button(q.title,()=>latest?reviewQuiz(q,latest):takeQuiz(q),row).className="quiz-title";
      row.append(el("p",quizCaption(q),"note"));
      if(latest)button("Review quiz",()=>reviewQuiz(q,latest),row);
      button(latest?"Retake quiz":"Take quiz",()=>takeQuiz(q),row);
    }
  }
}
async function nextQuestion(){
  const activeAttempt = attempt;
  const version = revision;
  try {
    if(!question) question = await api("attempt/next",{attemptId:activeAttempt});
  } catch(error) {
    if(error.status !== 404) throw error;
    try {
      const result = await api("attempt/result?attemptId="+activeAttempt);
      clearAttempt(); showResult(result); return;
    } catch(resultError) {
      if(resultError.status !== 404) throw resultError;
      clearAttempt();
      panel("Quiz unavailable","This attempt expired or the server restarted. Choose a quiz to begin again.");
      button("Choose course",()=>go("courses")); return;
    }
  }
  if(version !== revision) return;
  content.querySelectorAll(".quiz-question").forEach(node=>node.remove());
  const current=question;
  const p=panel("Question",studyText(current.prompt));
  p.classList.add("quiz-question");
  const f=el("form");const group=el("fieldset");group.append(el("legend","Choose one answer"));
  current.options.forEach((text,index)=>{const label=el("label",null,"option");const radio=el("input");radio.type="radio";radio.name="answer";radio.value=index;radio.required=true;label.append(radio,document.createTextNode(studyText(text)));group.append(label);});
  f.append(group);p.append(f);
  const submit=el("button","Submit answer","btn");submit.type="submit";f.append(submit);
  f.onsubmit=async e=>{
    e.preventDefault();if(submit.disabled)return;submit.disabled=true;
    try{
      const answer=await api("attempt/answer",{attemptId:activeAttempt,questionId:current.id,answerIndex:new FormData(f).get("answer")});
      question=null;f.replaceChildren(el("p",answer.correct?"Correct answer.":"Incorrect answer."));
      if(answer.finished){const result=answer.result || await api("attempt/result?attemptId="+attempt);clearAttempt();showResult(result); }
      else {
        const next = button("Next question",async()=>{await nextQuestion();next.remove();},p);
      }
    }catch(error){notice(error.message);submit.disabled=false;}
  };
}
function updateAccount(){
  const account=document.querySelector("#account-link");
  account.hidden=Boolean(user);
  const profile=document.querySelector("#profile-menu");
  profile.hidden=!user;
  setProfile(false);
  document.querySelector("#profile-email").textContent=user?.email || "";
  const page=location.hash.slice(1)||"home";
  const active=["about","home"].includes(page)?page:["login","register","verify"].includes(page)?"":"dashboard";
  for(const tab of document.querySelectorAll("[data-section]")){
    if(tab.dataset.section===active)tab.setAttribute("aria-current","page");
    else tab.removeAttribute("aria-current");
  }
  const tutor=document.querySelector("#arc-chatbot");
  tutor.hidden=false;
  tutor.classList.toggle("tutor-active",page==="chat");
}
const profileMenu=document.querySelector("#profile-menu");
const profileTrigger=profileMenu.querySelector(".profile");
function setProfile(open){
  profileTrigger.setAttribute("aria-expanded",String(open));
  profileMenu.querySelector(".profile-panel").inert=!open;
}
profileTrigger.onclick=()=>setProfile(profileTrigger.getAttribute("aria-expanded")!=="true");
document.addEventListener("click",event=>{if(!profileMenu.contains(event.target))setProfile(false);});
profileMenu.addEventListener("focusout",event=>{if(event.relatedTarget && !profileMenu.contains(event.relatedTarget))setProfile(false);});
document.addEventListener("keydown",event=>{
  if(event.key==="Escape" && profileTrigger.getAttribute("aria-expanded")==="true"){
    setProfile(false);profileTrigger.focus();
  }
});
document.querySelector("#profile-logout").onclick=async()=>{
  try{await api("logout",{});clearSession();updateAccount();go("login");}
  catch(error){notice(error.message);}
};
const ready=(async()=>{
  if(!token || performance.getEntriesByType("navigation")[0]?.type!=="reload")return;
  const identity=await api("me");
  if(identity.accountType!=="TEACHER_ORG"){await api("attempt/reset",{});clearAttempt();}
  user=identity;
})().catch(error=>{if(error.status!==401)throw error;});
function refresh(){ready.then(render).catch(error=>notice(error.message));}
window.addEventListener("hashchange",refresh);
document.querySelector("#arc-chatbot").onclick=()=>{
  if(user?.accountType==="TEACHER_ORG"){notice("AI Tutor is available to student and personal accounts.");return;}
  if(location.hash==="#chat"){document.querySelector('textarea[name="message"]')?.focus();return;}
  if(!token){afterLogin="chat";go("login");if(location.hash==="#login")notice("Please sign in to use the AI Tutor.");return;}
  go("chat");
};
refresh();
