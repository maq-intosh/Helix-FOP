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

// Role and subject controls change only what is visible in the presentation.
const roleControl = document.querySelector("#registration-role");
const teacherPicker = document.querySelector("#teacher-subjects");
const studentPicker = document.querySelector("#student-subjects");
const previewLink = document.querySelector("#preview-choice");

function displayRole(role) {
  roleControl.value = role;
  const isTeacher = role === "Teacher";
  teacherPicker.hidden = !isTeacher;
  studentPicker.hidden = isTeacher;
  previewLink.href = isTeacher ? "#teacher" : "#student";
  previewLink.textContent = isTeacher ? "Preview my teacher workspace →" : "Preview my student workspace →";
  document.querySelector("#course-status").textContent = "";
}
roleControl.addEventListener("change", () => displayRole(roleControl.value));

function updateSubjects(role) {
  const selected = document.querySelectorAll('input[name="' + role + '-subject"]:checked');
  const names = Array.from(selected, box => box.value);
  document.querySelector("#" + role + "-summary").textContent =
    names.length ? names.join(" · ") : "Choose your subjects in the registration preview.";
}
function updateAllSubjects() {
  updateSubjects("teacher");
  updateSubjects("student");
}
for (const picker of [teacherPicker, studentPicker]) {
  picker.addEventListener("change", updateAllSubjects);
}

function showCourseOption(picker, role, name, selectIt) {
  const existing = Array.from(picker.querySelectorAll("input[type=checkbox]"))
    .find(box => box.value.toLowerCase() === name.toLowerCase());
  if (existing) {
    if (selectIt) existing.checked = true;
    return;
  }
  const box = document.createElement("input");
  box.type = "checkbox";
  box.name = role + "-subject";
  box.value = name;
  box.checked = selectIt;
  const label = document.createElement("label");
  label.className = "course-option";
  label.append(box, " " + name);
  const options = picker.querySelectorAll(".course-option");
  options[options.length - 1].after(label);
}

function addCourse() {
  const field = document.querySelector("#course-name");
  const name = field.value.trim();
  if (!name) { field.focus(); return; }
  showCourseOption(teacherPicker, "teacher", name, true);
  showCourseOption(studentPicker, "student", name, false);
  document.querySelector("#course-status").textContent = name + " is available in this preview.";
  field.value = "";
  updateAllSubjects();
}
document.querySelector("#add-course").addEventListener("click", addCourse);
document.querySelector("#course-name").addEventListener("keydown", event => {
  if (event.key === "Enter") { event.preventDefault(); addCourse(); }
});
for (const link of document.querySelectorAll("[data-study]")) {
  link.addEventListener("click", () => {
    displayRole("Student");
    showCourseOption(studentPicker, "student", link.dataset.study, true);
    updateSubjects("student");
  });
}
for (const link of document.querySelectorAll("[data-edit-role]")) {
  link.addEventListener("click", () => displayRole(link.dataset.editRole === "teacher" ? "Teacher" : "Student"));
}

// Example material for the offline presentation.
const studyLessons = {
  binary: {
    summary: "Each binary column represents a power of two. A column total of two produces a 0 and carries 1 into the next column.",
    example: "11 + 1 = 100. Add the rightmost digits first. Both columns produce a carry.",
    cards: [["What is 1 + 1 in binary?", "10. Write 0 and carry 1."], ["What is the place value of the third digit from the right?", "Four, which is 2 squared."]],
    practice: ["Calculate 101 + 11 in binary.", "Align 101 above 011. Begin with the rightmost digit.", "101 + 011 = 1000. The decimal check is 5 + 3 = 8."]
  },
  java: {
    summary: "A for loop has an initial value, a condition and an update. Java checks the condition before each iteration.",
    example: "for (int i = 0; i < 3; i++) prints 0, 1, 2 when its body calls System.out.println(i).",
    cards: [["When is the loop condition checked?", "Before each iteration."], ["What does i++ do?", "It adds one to i after the body in this loop."]],
    practice: ["Which values does i take in for (int i = 2; i <= 6; i += 2)?", "Start at 2. Include 6 because the condition uses <=.", "The loop body sees 2, 4 and 6. At 8 the condition fails."]
  },
  logic: {
    summary: "A conjunction p ∧ q is true only when both statements are true. De Morgan’s law gives its negation as ¬p ∨ ¬q.",
    example: "If p is true and q is false, p ∧ q is false. Its negation is true.",
    cards: [["When is p ∧ q true?", "When both p and q are true."], ["What is the negation of p ∧ q?", "¬p ∨ ¬q."]],
    practice: ["Negate ‘Sara studies Java and Python.’", "Negate each statement and change the conjunction to a disjunction.", "Sara does not study Java or Sara does not study Python (or both)."]
  }
};
const byId = id => document.getElementById(id);
const tutor = byId("tutor-dialog");
const lessonMenu = byId("tutor-lesson");
const lesson = () => studyLessons[lessonMenu.value];
let cardIndex = 0;
function appendMessage(author, text) {
  const message = document.createElement("div");
  message.className = author === "You" ? "message mine" : "message";
  const label = document.createElement("strong");
  label.textContent = author;
  message.append(label, document.createTextNode(text));
  byId("messages").append(message);
  byId("tutor-content").scrollTop = byId("tutor-content").scrollHeight;
}
function renderCard() {
  const cards = lesson().cards;
  byId("card-position").textContent = "Card " + (cardIndex + 1) + " of " + cards.length;
  byId("card-front").textContent = cards[cardIndex][0];
  byId("card-reverse").textContent = cards[cardIndex][1];
  byId("card-reverse").hidden = true;
  byId("flip-card").textContent = "Reveal answer";
}
function resetLesson() {
  byId("messages").replaceChildren();
  byId("question").value = "";
  cardIndex = 0;
  renderCard();
  const [prompt, hint, solution] = lesson().practice;
  byId("practice-title").textContent = prompt;
  byId("practice-hint").textContent = hint;
  byId("practice-work").textContent = solution;
  byId("practice-hint").hidden = byId("practice-work").hidden = true;
  byId("hint").textContent = "Show hint";
  byId("solution").textContent = "Show solution";
}
function replyTo(question) {
  if (!question.trim()) return;
  appendMessage("You", question.trim());
  const current = lesson();
  let reply = "This offline example supports a lesson explanation or a worked example. Choose either prompt below.";
  if (/example|demonstrate/i.test(question)) reply = current.example;
  else if (/explain|lesson|summary|summarise|summarize/i.test(question)) reply = current.summary;
  appendMessage("Arc Tutor · preview", reply);
  byId("question").value = "";
}
byId("arc-chatbot").addEventListener("click", () => {
  tutor.showModal();
  byId("close-tutor").focus();
});
byId("close-tutor").addEventListener("click", () => tutor.close());
tutor.addEventListener("close", () => byId("arc-chatbot").focus());
lessonMenu.addEventListener("change", resetLesson);
byId("question-form").addEventListener("submit", event => {
  event.preventDefault();
  replyTo(byId("question").value);
});
for (const button of document.querySelectorAll("[data-prompt]")) {
  button.onclick = () => replyTo(button.dataset.prompt);
}
for (const button of document.querySelectorAll("[data-tool]")) {
  button.onclick = () => {
    for (const choice of document.querySelectorAll("[data-tool]")) {
      const active = choice === button;
      choice.setAttribute("aria-pressed", active);
      byId("tool-" + choice.dataset.tool).hidden = !active;
    }
    byId("composer").hidden = button.dataset.tool !== "chat";
  };
}
byId("clear-chat").onclick = () => {
  byId("messages").replaceChildren();
  byId("question").value = "";
  byId("question").focus();
};
byId("flip-card").onclick = () => {
  const answer = byId("card-reverse");
  answer.hidden = !answer.hidden;
  byId("flip-card").textContent = answer.hidden ? "Reveal answer" : "Hide answer";
};
byId("next-card").onclick = () => {
  cardIndex = (cardIndex + 1) % lesson().cards.length;
  renderCard();
};
for (const [id, target, label] of [["hint","practice-hint","hint"],["solution","practice-work","solution"]]) {
  byId(id).onclick = () => {
    const content = byId(target);
    content.hidden = !content.hidden;
    byId(id).textContent = (content.hidden ? "Show " : "Hide ") + label;
  };
}
resetLesson();

// Java serves this page as frontend/index.html. Direct file access runs the presentation.
const live = /^https?:$/.test(location.protocol);
let pendingId = "";
let signedInRole = "";
async function api(path, data, options) {
  const response = await fetch("/api/" + path, options || (data ? {method:"POST",body:new URLSearchParams(data)} : {}));
  const text = await response.text();
  if (!response.ok) throw new Error(text || "Request failed.");
  return text;
}
function feedback(screen,text) {
  let note = screen.querySelector(".action-feedback");
  if (!note) {
    note = document.createElement("p");
    note.className = "action-feedback note";
    note.setAttribute("role","status");
    screen.querySelector(".panel").append(note);
  }
  note.textContent = text;
}
function action(screenId, label, handler) {
  const section = byId(screenId);
  const button = [...section.querySelectorAll("button")].find(b => b.textContent.trim() === label);
  button.disabled = false;
  button.onclick = async () => {
    button.disabled = true;
    try {await handler(section);}
    catch(error){feedback(section,error.message);}
    finally{button.disabled=false;}
  };
}
function openAccount(identity) {
  const [role] = identity.split("|");
  if (!["Teacher","Student"].includes(role)) throw Error("Open this page through Arc’s Java server.");
  signedInRole = role.toLowerCase();
  location.hash = signedInRole;
}
function emailValue(screen){return screen.querySelector('input[inputmode="email"]').value;}
function passwordValue(screen){return screen.querySelector('input[type="password"]').value;}
for (const input of document.querySelectorAll("#login input, #register input, #verify input")) input.readOnly = false;
action("register","Request code", async screen => {
  if(live){
    pendingId = await api("register",{
      name:screen.querySelector('input[type="text"]').value,
      email:emailValue(screen),role:roleControl.value,password:passwordValue(screen),
      confirm:screen.querySelectorAll('input[type="password"]')[1].value
    });
  }
  screen.querySelectorAll('input[type="password"]').forEach(input=>input.value="");
  location.hash="verify";
  feedback(byId("verify"),live?"Enter the code issued by your server.":"Preview only. No code was sent.");
});
action("verify","Resend code",()=>{location.hash="register";feedback(byId("register"),"Re-enter your password and request a fresh code.");});
action("verify","Verify account",async screen=>{
  if(live)openAccount(await api("verify",{id:pendingId,code:screen.querySelector("input").value}));
  else location.hash=roleControl.value.toLowerCase();
  screen.querySelector("input").value="";
});
action("login","Sign in",async screen=>{
  if(live)openAccount(await api("login",{email:emailValue(screen),password:passwordValue(screen)}));
  else location.hash=roleControl.value.toLowerCase();
  screen.querySelector('input[type="password"]').value="";
});
const privateNotes=document.createElement("div");
byId("study").append(privateNotes);
const teacherNotes=document.createElement("div");
byId("materials").append(teacherNotes);
function displayNote(parent,title,text){
  const card=document.createElement("details");
  const heading=document.createElement("summary");
  heading.textContent=title;
  const content=document.createElement("p");
  content.style.whiteSpace="pre-wrap";
  content.textContent=text;
  card.append(heading,content);
  parent.append(card);
}
async function loadNotes(){
  if(!live || !signedInRole)return;
  const parent=signedInRole==="teacher"?teacherNotes:privateNotes;
  const records=await api("lessons");
  parent.replaceChildren();
  for(const line of records.trim().split("\n").filter(Boolean)){
    const bytes=Uint8Array.from(atob(line),c=>c.charCodeAt(0));
    const [,title,...body]=new TextDecoder().decode(bytes).split("\n");
    displayNote(parent,title,body.join("\n"));
  }
}
for(const [screenId,label] of [["upload","Save lesson"],["study","Save private lesson"]]){
  const screen=byId(screenId);
  const fileInput=screen.querySelector('input[type="file"]');
  const text=screen.querySelector("textarea");
  fileInput.onchange=async()=>{
    const file=fileInput.files[0];
    if(!file)return;
    if(!live){feedback(screen,"File selected. Paste text below for the offline walkthrough.");return;}
    const saveButton=screen.querySelector("button");
    saveButton.disabled=fileInput.disabled=true;
    try{
      text.value=await api("import",null,{method:"POST",body:file,headers:{"X-Arc-Format":file.name.split(".").pop().toLowerCase()}});
      feedback(screen,"Review the extracted text before saving.");
    }catch(error){feedback(screen,error.message);}
    finally{saveButton.disabled=fileInput.disabled=false;}
  };
  action(screenId,label,async()=>{
    const title=screen.querySelector('input[type="text"]')?.value || fileInput.files[0]?.name || "Personal notes";
    if(live){await api("lessons",{title,text:text.value});await loadNotes();}
    else displayNote(screenId==="upload"?teacherNotes:privateNotes,title,text.value);
    if(screenId==="upload")location.hash="materials";
    feedback(screen,live?"Lesson saved.":"Lesson added for this walkthrough.");
  });
}
action("editor","Generate draft",screen=>{
  screen.querySelector("article").scrollIntoView();
  feedback(screen,"Showing the example draft. AI generation requires the Java quiz service.");
});
action("editor","Publish quiz",screen=>feedback(screen,"Publication preview complete. The Java quiz service will publish the reviewed draft."));
action("quiz","Submit answer",()=>{location.hash="results";});
if(live){
  const refreshIdentity=async()=>{
    try{const user=await api("me");if(user){openAccount(user);await loadNotes();}}
    catch(error){feedback(byId("login"),error.message);}
  };
  refreshIdentity();
  for(const id of ["teacher","student"]){
    const exit=document.createElement("button");
    exit.className="btn alt";exit.textContent="Sign out";
    exit.onclick=async()=>{try{await api("logout",{});location.replace(location.pathname);}catch(e){feedback(byId(id),e.message);}};
    byId(id).append(exit);
  }
}
window.addEventListener("hashchange",()=>{
  if(["#materials","#study"].includes(location.hash))loadNotes().catch(e=>feedback(byId(location.hash.slice(1)),e.message));
});
