<template>
  <header class="masthead">
    <RouterLink class="brand" to="/practice"><span aria-hidden="true" class="mark"></span>MindLoop</RouterLink>
    <nav aria-label="主导航">
      <RouterLink to="/practice">面试练习</RouterLink>
      <RouterLink to="/library">资料与题库</RouterLink>
      <RouterLink to="/history">成绩历史</RouterLink>
      <RouterLink to="/settings">系统设置</RouterLink>
    </nav>
  </header>
  <RouterView />
</template>
