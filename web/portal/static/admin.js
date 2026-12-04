(function () {
  var b = document.getElementById('copy-code'), c = document.getElementById('issued-code');
  if (!b || !c) return;
  b.addEventListener('click', function () {
    var t = c.textContent.trim();
    function done(ok) { b.textContent = ok ? 'Copied' : 'Select and copy the code above'; }
    if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(t).then(function () { done(true); }, function () { done(false); });
    } else { done(false); }
  });
})();
