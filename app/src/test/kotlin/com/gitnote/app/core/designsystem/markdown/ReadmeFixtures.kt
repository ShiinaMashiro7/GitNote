package com.gitnote.app.core.designsystem.markdown

/**
 * 真实 README 测试片段：sindresorhus/awesome（main 分支 readme.md）的开头，保留原有制表符缩进，
 * 一直到 "## Contents" 后的前两条目录项。用于回归 `<br>` 在块边界/图片段落之后不得产生
 * “仅含反斜杠”的空行。
 */
internal val awesomeRealHeader: String =
  """
  <div align="center">
  	<img width="500" height="350" src="media/logo.svg" alt="Awesome">
  	<br>
  	<br>
  	<br>
  	<br>
  	<div>
  		<sub>Check out my macOS app</sub>
  		<br>
  		<h2>
  			<a href="https://sindresorhus.com/supercharge">Supercharge</a>
  			<br>
  			<sup>Elevate your Mac experience</sup>
  		</h2>
  	</div>
  	<br>
  	<br>
  	<br>
  	<br>
  	<hr>
  	<p>
  		<sup>
  			<a href="https://github.com/sponsors/sindresorhus">My open source work is supported by the community</a>
  		</sup>
  	</p>
  	<p>
  		<sup>Special thanks to:</sup>
  		<br>
  		<br>
  		<br>
  		<a href="https://depot.dev?utm_source=github&utm_medium=sindresorhus">
  			<div>
  				<picture>
  					<source width="180" media="(prefers-color-scheme: dark)" srcset="https://sindresorhus.com/assets/thanks/depot-logo-dark.svg">
  					<source width="180" media="(prefers-color-scheme: light)" srcset="https://sindresorhus.com/assets/thanks/depot-logo-light.svg">
  					<img width="180" src="https://sindresorhus.com/assets/thanks/depot-logo-light.svg" alt="Depot logo">
  				</picture>
  			</div>
  			<b>Fast remote container builds and GitHub Actions runners.</b>
  		</a>
  		<br>
  		<br>
  		<br>
  	</p>
  	<hr>
  	<br>
  	<br>
  	<br>
  	<br>
  </div>
  <p align="center">
  	<a href="awesome.md">What is an awesome list?</a>&nbsp;&nbsp;&nbsp;
  	<a href="contributing.md">Contribution guide</a>&nbsp;&nbsp;&nbsp;
  	<a href="create-list.md">Creating a list</a>&nbsp;&nbsp;&nbsp;
  	<a href="https://twitter.com/awesome__re">Twitter</a>&nbsp;&nbsp;&nbsp;
  	<a href="https://github.com/sindresorhus/awesome/commits.atom">Subscribe (RSS)</a>&nbsp;&nbsp;&nbsp;
  </p>
  <br>
  <br>
  <p align="center">
  	Just type <a href="https://awesome.re"><code>awesome.re</code></a> to go here. Check out my <a href="https://sindresorhus.com/apps">apps</a> and follow me on <a href="https://twitter.com/sindresorhus">Twitter</a>.
  </p>
  <br>
  <br>
  <br>

  ## Contents

  - [Platforms](#platforms)
  - [Programming Languages](#programming-languages)
  """.trimIndent() + "\n"
