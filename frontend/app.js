// View navigation works through ordinary links and CSS.
// Announce the newly visible screen to keyboard and screen-reader users.
function focusScreenHeading() {
  const screenId = window.location.hash.slice(1) || "home";
  const screen = document.getElementById(screenId);
  const heading = screen?.querySelector("h1");
  if (heading) {
    document.title = heading.textContent.trim() + " · Arc Learning";
    heading.tabIndex = -1;
    heading.focus({ preventScroll: true });
    window.scrollTo(0, 0);
  }
}
window.addEventListener("hashchange", focusScreenHeading);

// Presentation preferences last for the current page visit.
const root = document.documentElement;
const mediaTheme = matchMedia("(prefers-color-scheme: dark)");
function applyTheme() {
  const choice = document.querySelector('input[name="display"]:checked').value;
  root.dataset.mode = choice === "system" ? (mediaTheme.matches ? "dark" : "light") : choice;
}
for (const input of document.querySelectorAll('input[name="display"]')) input.onchange = applyTheme;
mediaTheme.addEventListener("change", applyTheme);

for (const radio of document.querySelectorAll('input[name="accent"]')) {
  radio.addEventListener("change", () => {
    root.dataset.accent = radio.value;
  });
}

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
let attempt = sessionStorage.getItem("arc-attempt") || null;
function clearAttempt() {
  attempt = null; question = null;
  sessionStorage.removeItem("arc-attempt");
  nav.querySelector('a[href="#quiz"]')?.remove();
}
function clearSession() {
  token = ""; user = null; course = null; topic = null;
  clearAttempt(); sessionStorage.removeItem("arc-token");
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
    try { await run(); } catch (error) { status.textContent = error.message; }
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
    catch (error) { status.textContent = error.message; }
    finally { b.disabled = false; }
  };
  content.append(f); return f;
}
function go(page) { location.hash = page; }
function panel(title, text) {
  const p = el("article", null, "panel");
  p.append(el("h2", title));
  if (text) p.append(el("p", text));
  content.append(p); return p;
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
async function render() {
  const version = ++revision;
  const page = location.hash.slice(1) || "home";
  document.querySelectorAll(".screen").forEach(s => s.style.display = "none");
  const screen=document.querySelector(page==="home" ? "#home" : "#workspace");
  if(!matchMedia("(prefers-reduced-motion: reduce)").matches){
    screen.animate([{opacity:0,transform:"translateY(7px)"},{opacity:1,transform:"translateY(0)"}],{duration:220,easing:"ease-out"});
  }
  updateAccount();
  if(token && !user){
    const identity=await api("me");
    if(version!==revision)return;
    user=identity; updateAccount();
  }
  if(user && page==="login"){go("courses");return;}
  if (page === "home") { document.querySelector("#home").style.display = "block"; return; }
  document.querySelector("#workspace").style.display = "block";
  content.replaceChildren(); nav.replaceChildren(); status.textContent = "";
  const title = el("h1", page.replaceAll("-", " "));
  content.append(title); title.tabIndex = -1; title.focus();
  document.title = title.textContent + " · Arc Learning";
  const link = (label, target) => { const a = el("a",label,"btn alt"); a.href="#"+target; nav.append(a); };
  link("Home","home");
  if (page === "about") { panel("About Arc","Study your course material, practise quizzes, review flashcards, and plan your revision."); return; }
  if (["login","register","verify"].includes(page)) {
    const signup = page !== "login";
    title.textContent = signup ? "Create a personal account" : "Sign in";
    form(signup ? "Start learning" : "Welcome back", f => {
      if (signup) field(f,"Name","name");
      field(f,"Email","email","email").autocomplete="email";
      field(f,"Password","password","password").autocomplete=signup?"new-password":"current-password";
      if (signup) field(f,"Confirm password","confirm","password").autocomplete="new-password";
    }, signup ? "Create account" : "Sign in", async data => {
      if (signup) {
        if (data.password !== data.confirm) throw Error("Passwords must match.");
        delete data.confirm; await api("register",data); go("login");
        return;
      }
      const identity = await api("login",data);
      clearSession(); token=identity.token; user=identity; sessionStorage.setItem("arc-token",token);
      go(afterLogin==="chat" && user.accountType!=="TEACHER_ORG"?"chat":"courses"); afterLogin="courses";
    });
    link(signup ? "Sign in" : "Create personal account",signup ? "login" : "register");
    if (signup) content.append(el("p","Organisation accounts are provided by your organisation."));
    return;
  }
  if (!token) { afterLogin=page==="chat"?"chat":"courses"; go("login"); return; }
  if (!user) user = await api("me");
  if (version !== revision) return;
  link("Courses","courses"); if(user.accountType !== "TEACHER_ORG") link("Progress","results");
  if(attempt) link("Resume quiz","quiz");
  button("Sign out",async()=>{
    try { await api("logout",{}); }
    finally {clearSession();go("login");}
  },nav);
  if (course) {link("Topics","topics");link("Quizzes","quizzes");if(user.accountType !== "TEACHER_ORG"){link("Revision planner","prediction");link("AI Tutor","chat");}}
  if (topic) {link("Documents","materials");link("Flashcards","cards");}
  async function get(path, params) {
    const data = await api(path + (params ? "?" + new URLSearchParams(params) : ""));
    return version === revision ? data : null;
  }
  if (["courses","teacher","student"].includes(page)) {
    title.textContent = user.name + "’s workspace";

    const rows=await get("courses");
    if(!rows)return;
    if(user.canCreateCourse){
      const controls=panel("Manage courses");
      const name=field(controls,"New course name","name");
      const select=field(controls,"Course to delete","deleteCourse","text",rows.map(c=>[c.id,c.name]));
      const actions=el("div",null,"actions");controls.append(actions);
      const note=el("p");note.setAttribute("role","status");
      const add=button("Add course",async()=>{
        const limit="The maximum course limit is 6. Please delete a course first to add another one.";
        function warn(){
          note.textContent=limit;
          if(!matchMedia("(prefers-reduced-motion: reduce)").matches)
            add.animate([0,-4,4,-3,3,0].map(x=>({transform:"translateX("+x+"px)"})),{duration:270});
        }
        if(rows.length>=6){warn();return;}
        if(!name.reportValidity())return;
        try{await api("courses/create",{name:name.value});}catch(e){if(e.status===409){warn();return;}throw e;}
        await render();
      },actions);
      const del=button("Delete course",async()=>{
        if(!confirm("Delete "+select.selectedOptions[0].text+" from the workspace?"))return;
        await api("courses/delete",{courseId:select.value});
        if(course && String(course.id)===select.value){course=null;topic=null;}
        await render();
      },actions);
      select.disabled=del.disabled=!rows.length;controls.append(note);
    }else panel("Course access","Only teachers can add courses for student accounts.");
    if(!rows.length)panel("Your courses","No courses available yet.");
    for(const c of rows)button(c.name,()=>{course=c;topic=null;go("topics");},panel(c.name));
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
  if(!course){go("courses");return;}
  content.append(el("p",course.name,"kicker"));
  if(page==="topics"){
    if(course.canEdit)form("New topic",f=>field(f,"Topic name","name"),"Create",async d=>{await api("topics/create",{...d,courseId:course.id});await render();});
    const rows=await get("topics",{courseId:course.id});if(!rows)return;
    if(!rows.length)panel("Topics","No topics yet.");
    for(const t of rows)button("Open topic",()=>{topic=t;go("materials");},panel(t.name));
  } else if(["quizzes","editor","quiz","class-results"].includes(page)){
    if(page==="quiz" && attempt){await nextQuestion();return;}
    if(topic)form("Create quiz",f=>{
      field(f,"Title","title");
      field(f,"Mode","mode","text",["EASY","MEDIUM","HARD","DYNAMIC"].map(x=>[x,x]));
      const length=field(f,"Questions","length","number");length.min=1;length.max=25;length.value=5;
    },"Create",async d=>{await api("quizzes/create",{...d,topicId:topic.id});await render();});
    else content.append(el("p","Open a topic to create a quiz."));
    const rows=await get("quizzes",{courseId:course.id});if(!rows)return;
    if(!rows.length)panel("Quizzes","No quizzes available.");
    for(const q of rows){
      const p=panel(q.title,q.mode+" · "+q.length+" questions · "+q.scope+" · "+(q.published?"Published":"Draft"));
      if(user.accountType==="TEACHER_ORG"){
        if(!q.published && q.scope==="ORG_SHARED")button("Publish",async()=>{await api("quizzes/publish",{quizId:q.id});await render();},p);
        button("Class results",async()=>{const r=await get("teacher/results",{quizId:q.id});if(r)table(r);const w=await get("teacher/weakTopics",{quizId:q.id});if(w){panel("Topics to review");table(w);}},p);
      }else button("Start quiz",async()=>{const a=await api("attempt/start",{quizId:q.id});attempt=a.attemptId;sessionStorage.setItem("arc-attempt",attempt);question=null;go("quiz");if(page==="quiz")await render();},p);
    }
  }else if(page==="prediction"){
    try {
      const plan=await get("plan",{courseId:course.id});
      if(plan)panel("Your revision plan",plan.text||"No plan yet.");
    } catch(error) {
      if(error.status !== 404) throw error;
      panel("Your revision plan","No plan yet. Generate one from your course material.");
    }
    button("Generate plan",async()=>{const p=await api("plan/generate",{courseId:course.id});panel("Revision plan",p.text);});
  }else if(page==="chat"){
    const messages=panel("Study companion","Ask about your selected course"+(topic?" and "+topic.name:"")+".");
    messages.setAttribute("role","log");
    form("Ask Arc",f=>field(f,"Your question","message","textarea"),"Send",async(d,f)=>{
      messages.append(el("p","You — "+d.message));
      const reply=el("p","Arc is thinking…");
      messages.append(reply);
      const controller=new AbortController();
      const deadline=setTimeout(()=>controller.abort(),15000);
      try {
        const r=await api("chat",{...d,courseId:course.id,...(topic?{topicId:topic.id}:{})},undefined,controller.signal);
        reply.textContent="Arc — "+r.reply;
        f.reset();
      } catch(error) {
        if(controller.signal.aborted || error.status===504){
          reply.textContent="Arc — The server is busy. Please try again.";
        } else {
          reply.remove();
          throw error;
        }
      } finally { clearTimeout(deadline); }
    });
  }else{
    if(!topic){go("topics");return;}
    content.append(el("h2",topic.name));
    if(page==="cards"){
      const cards=await get("flashcards",{topicId:topic.id});if(!cards)return;
      if(!cards.length)panel("Flashcards","No cards yet. Generate a deck from your topic documents.");
      for(const c of cards){const d=el("details",null,"panel");d.append(el("summary",c.front),el("p",c.back));content.append(d);}
      if(user.accountType !== "TEACHER_ORG") button("Generate flashcards",async()=>{await api("flashcards/generate",{topicId:topic.id});await render();});
    }else{
      if(course.canEdit){
      form("Add notes",f=>field(f,"Choose a file","file","file"),"Upload",async(_,f)=>{
        const file=f.elements.file.files[0];await api("upload",{topicId:topic.id,filename:file.name},file);await render();
      });
      form("Paste text notes",f=>{field(f,"Filename","filename").value="notes.txt";field(f,"Notes","text","textarea");},"Save notes",async d=>{await api("upload",{topicId:topic.id,filename:d.filename},new Blob([d.text],{type:"text/plain;charset=UTF-8"}));await render();});
      }
      const docs=await get("documents",{topicId:topic.id});if(!docs)return;
      if(!docs.length)panel("Documents","Upload your first document.");
      for(const d of docs){
        panel(d.filename,d.status);
        if(d.status==="NO_TEXT" && course.canEdit)form("Add transcript for "+d.filename,f=>field(f,"Transcript","text","textarea"),"Save transcript",async data=>{await api("documents/transcript",{documentId:d.id},new Blob([data.text],{type:"text/plain;charset=UTF-8"}));await render();});
      }
      button("Create quiz",()=>go("editor"));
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
  const p=panel("Question",current.prompt);
  p.classList.add("quiz-question");
  const f=el("form");const group=el("fieldset");group.append(el("legend","Choose one answer"));
  current.options.forEach((text,index)=>{const label=el("label",null,"option");const radio=el("input");radio.type="radio";radio.name="answer";radio.value=index;radio.required=true;label.append(radio,document.createTextNode(text));group.append(label);});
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
    }catch(error){status.textContent=error.message;submit.disabled=false;}
  };
}
function updateAccount(){
  const account=document.querySelector("#account-link");
  account.href=user?"#courses":"#login";
  account.textContent=user?"":"Sign in";
  account.classList.toggle("profile",Boolean(user));
  account.setAttribute("aria-label",user?"Open profile for "+user.name:"Sign in");
  account.title=user?user.name:"Sign in";
  document.querySelector("#arc-chatbot").hidden=user?.accountType==="TEACHER_ORG";
}
function refresh(){render().catch(e=>{status.textContent=e.message;});}
window.addEventListener("hashchange",refresh);
document.querySelector("#arc-chatbot").onclick=()=>go("chat");
refresh();
